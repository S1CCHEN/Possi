package com.possi.tvbox;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

import javax.net.ssl.HttpsURLConnection;

/**
 * Possi · 安全 DNS（DoH，DNS over HTTPS）
 *
 * 影视仓网络设置里有 DoH（阿里 / 腾讯 / 360）选项；国内运营商 DNS 对部分 CDN 域名
 * 会解析到很远的节点甚至被劫持，4K 流起播慢、播到一半换 CDN 就卡住，很多就是 DNS 的锅。
 *
 * 做法不依赖系统 Private DNS（Android 8 根本没有）：
 *   1) 自己用 HTTPS 查 RFC8484 的 DNS wire-format（阿里 / 腾讯 / 360 都支持）；
 *   2) 启用后把 JVM 默认 ProxySelector 指到本机 ProxyServer，HTTP/HTTPS（含 CONNECT）
 *      都由本机代理先 DoH 解析出目标 IP 再连 —— 这样 OkHttp（蜘蛛包）、
 *      HttpURLConnection（原生 Net / EXO）、图片下载全部共用同一套安全 DNS；
 *   3) IJK/FFmpeg 这种 native socket 不走 Java 代理，仍用系统 DNS（保持兼容）。
 * DoH 查询本身直连（Proxy.NO_PROXY），引导解析用系统 DNS 解析 DoH 服务器域名。
 */
final class Doh {

    static final String PREFS = "possi_settings";
    static final String KEY = "doh";
    static final String[] MODES = {"off", "alidns", "dnspod", "360"};
    static final String[] LABELS = {"关闭（系统 DNS）", "阿里 DNS · dns.alidns.com", "腾讯 DNS · doh.pub", "360 DNS · doh.360.cn"};
    private static final String[] HOSTS = {"", "dns.alidns.com", "doh.pub", "doh.360.cn"};

    private static final class Entry {
        InetAddress[] addrs;
        long expireAt;
    }

    private static final Map<String, Entry> CACHE = new ConcurrentHashMap<String, Entry>();
    private static volatile String mode = "off";
    private static volatile ProxySelector installedSelector;
    private static ProxySelector baseSelector;
    private static final Random RND = new Random();

    private Doh() {
    }

    static String mode(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "off");
    }

    static synchronized void init(Context ctx) {
        String m = mode(ctx);
        if (indexOf(m) < 0) m = "off";
        apply(ctx, m, true);
    }

    static String modeValue() {
        return mode;
    }

    static synchronized void setMode(Context ctx, String m) {
        if (m == null) m = "off";
        if (indexOf(m) < 0) m = "off";
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, m).apply();
        apply(ctx, m, true);
    }

    private static synchronized void apply(Context ctx, String m, boolean reset) {
        mode = m;
        CACHE.clear();
        if ("off".equals(m)) {
            if (installedSelector != null) {
                try {
                    ProxySelector.setDefault(baseSelector);
                } catch (Throwable ignored) {
                }
                installedSelector = null;
                SpiderHost.note("DoH: off (system DNS)");
            }
            return;
        }
        if (reset) installedSelector = null;
        install(ctx);
    }

    private static synchronized void install(Context ctx) {
        if (indexOf(mode) <= 0) return;
        try {
            int p = ProxyServer.port();
            if (p <= 0) p = ProxyServer.start();
            if (p <= 0) {
                SpiderHost.note("DoH: local proxy not ready");
                return;
            }
            if (installedSelector == null) {
                baseSelector = ProxySelector.getDefault();
                final int proxyPort = p;
                ProxySelector ps = new ProxySelector() {
                    @Override
                    public List<Proxy> select(URI uri) {
                        List<Proxy> direct = Collections.singletonList(Proxy.NO_PROXY);
                        try {
                            if ("off".equals(mode) || uri == null) return direct;
                            String host = uri.getHost();
                            String scheme = uri.getScheme();
                            if (host == null || scheme == null) return direct;
                            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                                return direct;
                            }
                            String h = host.toLowerCase(Locale.ROOT);
                            if (h.equals("localhost") || h.startsWith("127.") || h.equals("::1")
                                    || h.equals("[::1]") || isDohHost(h)) {
                                return direct;
                            }
                            if (isIpLiteral(h)) return direct;
                            return Collections.singletonList(new Proxy(Proxy.Type.HTTP,
                                    new InetSocketAddress("127.0.0.1", proxyPort)));
                        } catch (Throwable t) {
                            return direct;
                        }
                    }

                    @Override
                    public void connectFailed(URI uri, SocketAddress sa, java.io.IOException ioe) {
                    }
                };
                ProxySelector.setDefault(ps);
                installedSelector = ps;
                SpiderHost.note("DoH: " + mode + " via 127.0.0.1:" + p);
            }
        } catch (Throwable t) {
            SpiderHost.note("DoH install failed: " + t);
        }
    }

    private static boolean isDohHost(String host) {
        for (String h : HOSTS) if (!h.isEmpty() && h.equalsIgnoreCase(host)) return true;
        return false;
    }

    static boolean isIpLiteral(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = host;
        if (h.startsWith("[") && h.endsWith("]")) return true;
        for (int i = 0; i < h.length(); i++) {
            char c = h.charAt(i);
            if (!((c >= '0' && c <= '9') || c == '.' || c == ':')) return false;
        }
        return true;
    }

    private static int indexOf(String m) {
        for (int i = 0; i < MODES.length; i++) if (MODES[i].equals(m)) return i;
        return -1;
    }

    /** 给 ProxyServer / 直接 socket 用：按当前 DoH 设置解析目标主机 */
    static InetAddress[] resolve(String host) throws Exception {
        String m = mode;
        if ("off".equals(m) || host == null || host.isEmpty() || isIpLiteral(host)) {
            return InetAddress.getAllByName(host);
        }
        String key = host.toLowerCase(Locale.ROOT);
        Entry e = CACHE.get(key);
        long now = System.currentTimeMillis();
        if (e != null && e.expireAt > now) return e.addrs;
        InetAddress[] out = query(key);
        if (out == null || out.length == 0) {
            /* DoH 挂了不能让所有网络请求跟着挂：退回系统 DNS，并短暂缓存避免反复超时 */
            try {
                out = InetAddress.getAllByName(host);
            } catch (Throwable t) {
                out = new InetAddress[0];
            }
            put(key, out, 20_000L);
            return out;
        }
        return out;
    }

    private static void put(String key, InetAddress[] addrs, long ttlMs) {
        if (CACHE.size() > 512) CACHE.clear();
        Entry e = new Entry();
        e.addrs = addrs;
        e.expireAt = System.currentTimeMillis() + ttlMs;
        CACHE.put(key, e);
    }

    /** 查一条 A 记录；失败返回 null */
    private static InetAddress[] query(String host) {
        int idx = indexOf(mode);
        if (idx <= 0) return null;
        String server = HOSTS[idx];
        try {
            if ("dnspod".equals(mode)) {
                /* 腾讯 doh.pub 的 wire GET 在部分机型会被网关判 502，直接用它的 JSON 接口 */
                List<InetAddress> alt = queryJson(server, host, 1);
                if (alt != null && !alt.isEmpty()) {
                    InetAddress[] arr = alt.toArray(new InetAddress[0]);
                    put(host, arr, 120_000L);
                    return arr;
                }
            }
            byte[] resp = null;
            try {
                resp = exchange(server, host, 1);
            } catch (Throwable wireErr) {
                /* 阿里还有 JSON 版接口 /resolve：发行版 /dns-query 偶发 500 时兜底 */
                if ("alidns".equals(mode)) {
                    List<InetAddress> alt = queryJson(server, host, 1);
                    if (alt != null && !alt.isEmpty()) {
                        InetAddress[] arr = alt.toArray(new InetAddress[0]);
                        put(host, arr, 120_000L);
                        return arr;
                    }
                }
                throw wireErr;
            }
            long[] ttl = new long[]{60};
            List<InetAddress> list = new ArrayList<InetAddress>();
            parseAnswers(resp, list, ttl);
            if (list.isEmpty()) {
                /* 有的网络只走 IPv6：再查一次 AAAA */
                byte[] resp6 = exchange(server, host, 28);
                parseAnswers(resp6, list, ttl);
            }
            if (list.isEmpty()) return null;
            InetAddress[] arr = list.toArray(new InetAddress[0]);
            long ms = Math.max(60_000L, Math.min(3_600_000L, ttl[0] * 1000L));
            put(host, arr, ms);
            return arr;
        } catch (Throwable t) {
            SpiderHost.note("DoH query fail " + host + ": " + t);
            return null;
        }
    }

    private static byte[] exchange(String server, String host, int qtype) throws Exception {
        byte[] req = buildQuery(host, qtype);
        String b64 = android.util.Base64.encodeToString(req,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
        java.net.URL u = new java.net.URL("https://" + server + "/dns-query?dns=" + b64);
        /* DoH 服务器域名已在 ProxySelector 里放行 DIRECT，这里直接走默认连接即可 */
        HttpsURLConnection conn = (HttpsURLConnection) u.openConnection();
        conn.setConnectTimeout(4500);
        conn.setReadTimeout(4500);
        /* 阿里 / 腾讯的 DoH 网关对缺失 Accept 的 HttpsURLConnection 会回 500/502，
           必须和普通网页 GET 一样带通配 Accept 与 Accept-Language；不要带
           Accept-Encoding: gzip（wire 响应要原样字节解析） */
        conn.setRequestProperty("Accept", "*/*");
        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
        conn.setRequestProperty("User-Agent", Net.UA_DEFAULT);
        if (conn.getResponseCode() != 200) throw new java.io.IOException("DoH HTTP " + conn.getResponseCode());
        InputStream in = conn.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
            if (bo.size() > 65535) break;
        }
        in.close();
        conn.disconnect();
        return bo.toByteArray();
    }

    /** DoH JSON API：阿里 / 腾讯都支持 https://<server>/resolve?name=…&type=A */
    private static List<InetAddress> queryJson(String server, String host, int qtype) {
        try {
            java.net.URL u = new java.net.URL("https://" + server + "/resolve?name="
                    + java.net.URLEncoder.encode(host, "UTF-8") + "&type=" + (qtype == 28 ? "AAAA" : "A"));
            HttpsURLConnection conn = (HttpsURLConnection) u.openConnection();
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(4500);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("User-Agent", Net.UA_DEFAULT);
            if (conn.getResponseCode() != 200) return null;
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            conn.disconnect();
            org.json.JSONObject jo = new org.json.JSONObject(bo.toString("UTF-8"));
            org.json.JSONArray ans = jo.optJSONArray("Answer");
            if (ans == null) return null;
            List<InetAddress> out = new ArrayList<InetAddress>();
            for (int i = 0; i < ans.length(); i++) {
                org.json.JSONObject o = ans.optJSONObject(i);
                if (o == null) continue;
                int ty = o.optInt("type");
                String data = o.optString("data", "");
                if (ty == 1 && data.indexOf(':') < 0) {
                    try {
                        out.add(InetAddress.getByName(data));
                    } catch (Throwable ignored) {
                    }
                }
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] buildQuery(String host, int qtype) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int id = RND.nextInt(65535);
        bo.write((id >> 8) & 0xFF);
        bo.write(id & 0xFF);
        bo.write(0x01); bo.write(0x00); /* RD */
        bo.write(0x00); bo.write(0x01); /* QDCOUNT */
        bo.write(0); bo.write(0); bo.write(0); bo.write(0);
        bo.write(0); bo.write(0); bo.write(0); bo.write(0);
        String h = host.toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        for (String part : h.split("\\.")) {
            byte[] pb = part.getBytes("UTF-8");
            if (pb.length > 63) throw new java.io.IOException("label too long");
            bo.write(pb.length);
            bo.write(pb);
        }
        bo.write(0);
        bo.write((qtype >> 8) & 0xFF); bo.write(qtype & 0xFF);
        bo.write(0x00); bo.write(0x01);
        return bo.toByteArray();
    }

    /** 只取 Answer 区的 A / AAAA；CNAME 跳过，TTL 取最小值 */
    private static void parseAnswers(byte[] d, List<InetAddress> out, long[] ttl) throws Exception {
        if (d == null || d.length < 12) return;
        int qd = ((d[4] & 0xFF) << 8) | (d[5] & 0xFF);
        int an = ((d[6] & 0xFF) << 8) | (d[7] & 0xFF);
        int p = 12;
        for (int i = 0; i < qd; i++) {
            p = skipName(d, p);
            p += 4;
        }
        for (int i = 0; i < an && p + 10 <= d.length; i++) {
            p = skipName(d, p);
            if (p + 10 > d.length) break;
            int type = ((d[p] & 0xFF) << 8) | (d[p + 1] & 0xFF);
            long t = (((long) (d[p + 4] & 0xFF)) << 24) | ((d[p + 5] & 0xFF) << 16)
                    | ((d[p + 6] & 0xFF) << 8) | (d[p + 7] & 0xFF);
            int rdlen = ((d[p + 8] & 0xFF) << 8) | (d[p + 9] & 0xFF);
            p += 10;
            if (p + rdlen > d.length) break;
            if (type == 1 && rdlen == 4) {
                byte[] ip = new byte[]{d[p], d[p + 1], d[p + 2], d[p + 3]};
                out.add(InetAddress.getByAddress(ip));
                if (t > 0 && t < ttl[0]) ttl[0] = t;
            } else if (type == 28 && rdlen == 16) {
                byte[] ip = new byte[16];
                System.arraycopy(d, p, ip, 0, 16);
                out.add(InetAddress.getByAddress(ip));
                if (t > 0 && t < ttl[0]) ttl[0] = t;
            }
            p += rdlen;
        }
    }

    private static int skipName(byte[] d, int p) {
        while (p < d.length) {
            int len = d[p] & 0xFF;
            if (len == 0) return p + 1;
            if ((len & 0xC0) == 0xC0) return p + 2;
            p += 1 + len;
        }
        return p;
    }

    /** 按 DoH（若开启）解析后连接目标；给 Direct Socket 场景（WebDAV / P2P）复用 */
    static void connectDirect(Socket sock, String host, int port, int timeoutMs) throws Exception {
        InetAddress[] addrs = resolve(host);
        Exception last = null;
        for (InetAddress a : addrs) {
            try {
                sock.connect(new InetSocketAddress(a, port), timeoutMs);
                return;
            } catch (Exception e) {
                last = e;
            }
        }
        if (last != null) throw last;
        throw new java.io.IOException("resolve failed: " + host);
    }

    static String modeLabel(Context ctx) {
        int i = indexOf(mode(ctx));
        return i < 0 ? LABELS[0] : LABELS[i];
    }
}
