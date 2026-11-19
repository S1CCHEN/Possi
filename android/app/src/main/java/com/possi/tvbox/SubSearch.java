package com.possi.tvbox;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Possi · 在线字幕
 *
 * 两条真接口，都要用户自己在「设置 · 字幕接口」里填一次凭据：
 *   · assrt 射手网(伪)  —— 中文字幕的主力，注册后给一个 32 位 token，免费额度 20 次/分钟
 *   · OpenSubtitles.com —— 国际站，注册后给 API Key，多语种
 * 没填凭据时如实报「未配置」，不做假按钮。
 *
 * 下载回来的可能是 .srt / .ass 单文件，也可能是 zip（assrt 常见）。
 * zip 用 JDK 自带的 ZipInputStream 解；rar 没有内置解压器，直接跳过并说明原因，
 * 不让用户对着一个「加载中」干等。
 */
final class SubSearch {

    static final String P_ASSRT = "assrt";
    static final String P_OSUB = "opensub";

    static class Item {
        String provider = "";
        String id = "";
        String name = "";
        String lang = "";
        String fmt = "";
        String extra = "";   // 备用（OpenSubtitles 的 file_id）
        String downUrl = "";
    }

    interface ListCb {
        void onList(List<Item> items, String error);
    }

    interface FileCb {
        void onFile(File file, String mime, String error);
    }

    private SubSearch() {
    }

    private static android.content.Context ctx;

    static void init(android.content.Context c) {
        if (c != null) ctx = c.getApplicationContext();
    }

    /** 字幕文件落在 cacheDir/sub 下，解出来的 .srt/.ass 直接交给 ExoPlayer */
    private static File subDir() {
        File d = new File(ctx.getCacheDir(), "sub");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /* ------------------------------ 搜索 ------------------------------ */

    static void search(final String provider, final String key, final String query, final ListCb cb) {
        if (query == null || query.trim().length() < 2) {
            cb.onList(null, "片名太短，搜不到");
            return;
        }
        final String q = query.trim();
        final String k = key == null ? "" : key.trim();
        if (k.isEmpty()) {
            cb.onList(null, P_ASSRT.equals(provider)
                    ? "未配置 assrt Token（设置 · 字幕接口）"
                    : "未配置 OpenSubtitles API Key（设置 · 字幕接口）");
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<Item> list = P_ASSRT.equals(provider)
                            ? searchAssrt(k, q) : searchOsub(k, q);
                    if (list.isEmpty()) cb.onList(null, "「" + q + "」没有搜到字幕");
                    else cb.onList(list, null);
                } catch (Throwable t) {
                    cb.onList(null, "字幕源错误：" + msg(t));
                }
            }
        }, "possi-sub-search").start();
    }

    private static List<Item> searchAssrt(String token, String q) throws Exception {
        String url = "https://api.assrt.net/v1/sub/search?token=" + enc(token)
                + "&q=" + enc(q) + "&cnt=15";
        org.json.JSONObject o = new org.json.JSONObject(httpText(url));
        if (o.optInt("status", -1) != 0) {
            throw new Exception(o.optString("errmsg", "assrt 返回 status=" + o.optInt("status")));
        }
        List<Item> out = new ArrayList<>();
        org.json.JSONObject sub = o.optJSONObject("sub");
        org.json.JSONArray subs = sub == null ? null : sub.optJSONArray("subs");
        for (int i = 0; subs != null && i < subs.length(); i++) {
            org.json.JSONObject s = subs.optJSONObject(i);
            if (s == null) continue;
            Item it = new Item();
            it.provider = P_ASSRT;
            it.id = String.valueOf(s.optInt("id", 0));
            it.name = s.optString("native_name", "字幕 " + (i + 1));
            it.fmt = s.optString("subtype", "");
            org.json.JSONObject lang = s.optJSONObject("lang");
            it.lang = lang == null ? "" : lang.optString("desc", "");
            String vn = s.optString("videoname", "");
            if (!vn.isEmpty()) it.extra = vn;
            if (!it.id.isEmpty() && !"0".equals(it.id)) out.add(it);
        }
        return out;
    }

    private static List<Item> searchOsub(String apiKey, String q) throws Exception {
        String url = "https://api.opensubtitles.com/api/v1/subtitles?query=" + enc(q)
                + "&languages=zh-cn,zh-tw,en&order_by=download_count&page=1";
        java.util.Map<String, String> h = new java.util.HashMap<>();
        h.put("Api-Key", apiKey);
        h.put("User-Agent", "PossiTV v1.0");
        h.put("Accept", "application/json");
        org.json.JSONObject o = new org.json.JSONObject(httpText(url, h));
        List<Item> out = new ArrayList<>();
        org.json.JSONArray data = o.optJSONArray("data");
        for (int i = 0; data != null && i < data.length(); i++) {
            org.json.JSONObject d = data.optJSONObject(i);
            if (d == null) continue;
            org.json.JSONObject a = d.optJSONObject("attributes");
            if (a == null) continue;
            org.json.JSONArray files = a.optJSONArray("files");
            if (files == null || files.length() == 0) continue;
            org.json.JSONObject f = files.optJSONObject(0);
            if (f == null) continue;
            Item it = new Item();
            it.provider = P_OSUB;
            it.id = String.valueOf(d.optInt("id", 0));
            it.extra = String.valueOf(f.optInt("file_id", 0));
            it.name = f.optString("file_name", "字幕 " + (i + 1));
            it.lang = a.optString("language", "");
            it.fmt = a.optString("format", "");
            if (it.extra.isEmpty() || "0".equals(it.extra)) continue;
            out.add(it);
        }
        return out;
    }

    /* ------------------------------ 下载 ------------------------------ */

    static void fetch(final String provider, final String key, final Item item, final FileCb cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String url = item.downUrl;
                    java.util.Map<String, String> h = new java.util.HashMap<>();
                    if (P_ASSRT.equals(provider)) {
                        if (url == null || url.isEmpty()) url = detailAssrt(key, item.id);
                    } else {
                        h.put("Api-Key", key);
                        h.put("User-Agent", "PossiTV v1.0");
                        url = osubLink(key, item.extra);
                    }
                    if (url == null || url.isEmpty()) throw new Exception("没有拿到下载地址");
                    byte[] data = httpBytes(url, h);
                    if (data == null || data.length < 16) throw new Exception("下载内容为空");
                    File f = unpack(data, item.name);
                    if (f == null) throw new Exception("压缩包里没有 .srt / .ass 文件（rar 暂不支持，换一条试试）");
                    cb.onFile(f, mimeOf(f.getName()), null);
                } catch (Throwable t) {
                    cb.onFile(null, "", msg(t));
                }
            }
        }, "possi-sub-fetch").start();
    }

    /** assrt detail：拿到真正的下载直链 */
    private static String detailAssrt(String token, String id) throws Exception {
        String url = "https://api.assrt.net/v1/sub/detail?token=" + enc(token) + "&id=" + enc(id);
        org.json.JSONObject o = new org.json.JSONObject(httpText(url));
        if (o.optInt("status", -1) != 0) {
            throw new Exception(o.optString("errmsg", "assrt detail status=" + o.optInt("status")));
        }
        org.json.JSONObject sub = o.optJSONObject("sub");
        org.json.JSONArray subs = sub == null ? null : sub.optJSONArray("subs");
        if (subs == null || subs.length() == 0) return "";
        org.json.JSONObject s = subs.optJSONObject(0);
        if (s == null) return "";
        org.json.JSONArray urls = s.optJSONArray("url");
        if (urls == null) return "";
        /* 优先 zip（里面常带多语种），其次第一个直链 */
        String first = "";
        for (int i = 0; i < urls.length(); i++) {
            org.json.JSONObject u = urls.optJSONObject(i);
            if (u == null) continue;
            String link = u.optString("url", "");
            if (link.isEmpty()) continue;
            if (first.isEmpty()) first = link;
            if (link.toLowerCase().endsWith(".zip")) return link;
        }
        return first;
    }

    /** OpenSubtitles：先换一次性直链，再下载 */
    private static String osubLink(String apiKey, String fileId) throws Exception {
        String url = "https://api.opensubtitles.com/api/v1/download";
        java.util.Map<String, String> h = new java.util.HashMap<>();
        h.put("Api-Key", apiKey);
        h.put("User-Agent", "PossiTV v1.0");
        h.put("Content-Type", "application/json");
        h.put("Accept", "application/json");
        String body = "{\"file_id\":" + fileId + ",\"sub_format\":\"srt\"}";
        org.json.JSONObject o = new org.json.JSONObject(httpText(url, h, "POST", body));
        String link = o.optString("link", "");
        if (link.isEmpty()) throw new Exception(o.optString("message", "OpenSubtitles 拒绝下载"));
        return link;
    }

    /* ------------------------------ 解包 ------------------------------ */

    /** 把下载到的字节变成磁盘上的一个 .srt / .ass 文件 */
    private static File unpack(byte[] data, String hint) throws Exception {
        File dir = subDir();
        if (!dir.exists()) dir.mkdirs();

        String lower = hint == null ? "" : hint.toLowerCase();
        boolean zip = lower.endsWith(".zip")
                || (data.length > 3 && (data[0] & 0xFF) == 0x50 && (data[1] & 0xFF) == 0x4B);
        if (zip) {
            ZipInputStream zin = new ZipInputStream(new java.io.ByteArrayInputStream(data));
            ZipEntry e;
            File best = null;
            int bestScore = -1;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String n = e.getName();
                String ln = n.toLowerCase();
                if (!(ln.endsWith(".srt") || ln.endsWith(".ass") || ln.endsWith(".ssa"))) continue;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int r;
                while ((r = zin.read(buf)) > 0) bo.write(buf, 0, r);
                /* 一个包里常有好几个语种：优先带「简/中/chs/zh」字样的那个 */
                int score = 0;
                if (ln.contains("简") || ln.contains("chs") || ln.contains("zh")) score += 3;
                if (ln.contains("中")) score += 2;
                if (ln.endsWith(".srt")) score += 1;
                if (score > bestScore) {
                    bestScore = score;
                    best = write(dir, n, bo.toByteArray());
                }
            }
            zin.close();
            return best;
        }

        if (lower.endsWith(".rar")) return null;

        /* 单文件：按内容猜扩展名 */
        String head = new String(data, 0, Math.min(data.length, 400), "UTF-8");
        String ext = head.contains("[Script Info]") || head.contains("Dialogue:") ? ".ass" : ".srt";
        return write(dir, "sub" + ext, data);
    }

    private static File write(File dir, String name, byte[] data) throws Exception {
        String base = name == null ? "sub" : name.replaceAll(".*/", "");
        if (base.isEmpty()) base = "sub.srt";
        File f = new File(dir, "s_" + Math.abs((base + data.length).hashCode()) + "_" + base);
        FileOutputStream fo = new FileOutputStream(f);
        fo.write(data);
        fo.close();
        return f;
    }

    static String mimeOf(String name) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.endsWith(".ass") || n.endsWith(".ssa")) return androidx.media3.common.MimeTypes.TEXT_SSA;
        if (n.endsWith(".vtt")) return androidx.media3.common.MimeTypes.TEXT_VTT;
        return androidx.media3.common.MimeTypes.APPLICATION_SUBRIP;
    }

    /* ------------------------------ 网络 ------------------------------ */

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }

    private static String msg(Throwable t) {
        if (t == null) return "未知错误";
        String m = t.getMessage();
        return (m == null || m.isEmpty()) ? t.getClass().getSimpleName() : m;
    }

    private static String httpText(String url) throws Exception {
        return httpText(url, null, "GET", null);
    }

    private static String httpText(String url, java.util.Map<String, String> headers) throws Exception {
        return httpText(url, headers, "GET", null);
    }

    private static String httpText(String url, java.util.Map<String, String> headers,
                                   String method, String body) throws Exception {
        byte[] b = request(url, headers, method, body);
        return b == null ? "" : new String(b, "UTF-8");
    }

    private static byte[] httpBytes(String url, java.util.Map<String, String> headers) throws Exception {
        return request(url, headers, "GET", null);
    }

    private static byte[] request(String url, java.util.Map<String, String> headers,
                                  String method, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setRequestMethod(method == null ? "GET" : method);
        c.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 8.0) PossiTV/1.0");
        if (headers != null) {
            for (java.util.Map.Entry<String, String> e : headers.entrySet()) {
                c.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        if (body != null) {
            c.setDoOutput(true);
            java.io.OutputStream os = c.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.flush();
            os.close();
        }
        int code = c.getResponseCode();
        InputStream in = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
            in.close();
        }
        c.disconnect();
        if (code < 200 || code >= 300) {
            String s = new String(bo.toByteArray(), "UTF-8");
            throw new Exception("HTTP " + code + (s.isEmpty() ? "" : " · " + s.substring(0, Math.min(90, s.length()))));
        }
        return bo.toByteArray();
    }
}
