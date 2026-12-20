package com.possi.tvbox;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

/**
 * Possi · 内置代理 HTTP 服务
 *
 * 两件事：
 * 1) 老职责：蜘蛛返回的原画地址形如 http://127.0.0.1:-1/proxy?do=m3u8&url=…&headers=…，
 *    端口 -1 是 TVBox 生态约定，宿主 App 要在本机起 /proxy 服务把请求转给蜘蛛包里的
 *    com.github.catvod.spider.ProxyOrigin.proxy(Map)。加固包只在 6677 上跑了它自己的
 *    网盘代理（/proxy/play/…，那个不动），/proxy?do=… 这条路由得我们自己补上。
 * 2) 新职责（V2.5.0）：安全 DNS（DoH）本地 HTTP 代理。开启 DoH 后 JVM 默认 ProxySelector
 *    把 HTTP/HTTPS 请求指到这台本地代理，本代理先用 DoH 解析目标域名再连 IP：
 *      - CONNECT host:port  → 200 后裸隧道透传（TLS 在客户端和源站之间端到端，证书校验不变）
 *      - GET http://host/path → 转发到 DoH 解析出的 IP（Host 头保持原域名）
 *    这样 OkHttp（蜘蛛包）、HttpURLConnection（原生 Net / EXO）、图片下载共用同一套安全 DNS。
 * 纯 ServerSocket 手写，不引第三方库。
 */
public final class ProxyServer {

    /** 优先用 9978~9999：部分 spider（玩偶哥哥等）的 ProxyOrigin.getUrl() 会扫这段端口找宿主服务，
        找到后才肯给出可用的 danmaku / 网盘代理地址；找不到就塞 127.0.0.1:-1（弹幕返回空）。
        6677 被加固包自己的网盘代理占着，6678 起是兜底端口。 */
    private static final int[] PORTS = buildPorts();

    private static int[] buildPorts() {
        int[] a = new int[22 + 6];
        for (int i = 0; i < 22; i++) a[i] = 9978 + i;
        for (int i = 0; i < 6; i++) a[22 + i] = 6678 + i;
        return a;
    }

    private static ServerSocket server;
    private static volatile boolean running;
    private static volatile int port;
    private static int errCount;

    private ProxyServer() {
    }

    static synchronized int port() {
        return running ? port : 0;
    }

    /** 起服务，返回真实端口；起不来返回 0（调用方按老逻辑原样放行） */
    public static synchronized int start() {
        if (running) return port;
        ServerSocket ss = null;
        int bound = -1;
        for (int p : PORTS) {
            try {
                ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress("127.0.0.1", p));
                bound = p;
                break;
            } catch (Throwable e) {
                try {
                    if (ss != null) ss.close();
                } catch (Throwable ignored) {
                }
                ss = null;
            }
        }
        if (ss == null) {
            SpiderHost.note("proxy server: 端口全被占用");
            return 0;
        }
        server = ss;
        port = bound;
        running = true;
        SpiderHost.note("proxy server: 127.0.0.1:" + bound);
        final ServerSocket listening = ss;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop(listening);
            }
        }, "possi-proxy-server");
        t.setDaemon(true);
        t.start();
        return bound;
    }

    private static void acceptLoop(ServerSocket ss) {
        while (running && !ss.isClosed()) {
            final Socket s;
            try {
                s = ss.accept();
            } catch (Throwable ignored) {
                continue;
            }
            /* 一个连接一个线程：播放器会同时开多条 Range 请求，
               以前串行 handle 会让后续分片一直排队，表现就是转圈等待 */
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        handle(s);
                    } catch (Throwable ignored) {
                    } finally {
                        try {
                            s.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }, "possi-proxy-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    /* ============================ 入口 ============================ */

    private static void handle(Socket s) throws Exception {
        s.setSoTimeout(15000);
        InputStream in = new BufferedInputStream(s.getInputStream(), 8192);
        String head = readHead(in);
        if (head == null || head.isEmpty()) return;
        int lineEnd = head.indexOf("\r\n");
        String requestLine = lineEnd < 0 ? head : head.substring(0, lineEnd);
        String headerText = lineEnd < 0 ? "" : head.substring(lineEnd + 2);
        String[] first = requestLine.split(" ");
        if (first.length < 2) return;
        String method = first[0];
        String target = first[1];
        Map<String, String> headers = parseHeaders(headerText);

        if ("CONNECT".equalsIgnoreCase(method)) {
            handleConnect(s, target);
            return;
        }
        if (target.startsWith("http://") || target.startsWith("https://")) {
            handleForward(s, in, method, target, headerText, headers);
            return;
        }
        if (target.startsWith("/relay")) {
            handleRelay(s, target, headers);
            return;
        }
        String pathOnly = target.contains("?") ? target.substring(0, target.indexOf('?')) : target;
        /* 与 FongMi 本地服务同款探测接口：spider 的 ProxyOrigin 靠它确认宿主端口 */
        if ("/device".equals(pathOnly)) {
            String js = "{\"ip\":\"http://127.0.0.1:" + port + "\",\"port\":" + port + ",\"name\":\"Possi\",\"type\":1}";
            reply(s.getOutputStream(), 200, "application/json; charset=utf-8", js.getBytes("UTF-8"), true);
            return;
        }
        if ("/".equals(pathOnly)) {
            reply(s.getOutputStream(), 200, "text/plain; charset=utf-8", "Possi proxy".getBytes("UTF-8"), true);
            return;
        }
        if (!pathOnly.startsWith("/proxy")) SpiderHost.note("proxy probe: " + requestLine);
        handleSpiderProxy(s, method, target, headers);
    }

    /* ============================ /relay 媒体中继（IJK/DoH/统一请求头） ============================ */

    /**
     * 把上游 URL 包成本机 HTTP 中继地址。
     * - IJK 的 FFmpeg 原生栈对 HTTPS / 自定义请求头 / DoH 支持很差（实测 https 直接 -10000），
     *   走本机 HTTP 中继由 Java 侧拉流：证书、重定向、Range、Referer/Cookie 全部补上；
     * - 开启 DoH 后 Java 侧 HttpURLConnection 走全局 ProxySelector，IJK 也间接用上安全 DNS；
     * - m3u8 响应会被改写成「分片也指向中继」，HLS 的 headers / Range / https 一并解决。
     */
    static String mediaRelayUrl(String url, Map<String, String> headers, boolean force) {
        if (url == null || url.isEmpty()) return "";
        String lower = url.toLowerCase(Locale.ROOT);
        boolean local = lower.contains("127.0.0.1") || lower.contains("localhost");
        boolean https = lower.startsWith("https://");
        boolean dohOn = !"off".equals(Doh.modeValue());
        if (local || (!https && !dohOn && !force)) return url;
        int p = port();
        if (p <= 0) p = start();
        if (p <= 0) return url;
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("http://127.0.0.1:").append(p).append("/relay?url=")
                    .append(URLEncoder.encode(url, "UTF-8"));
            if (headers != null && !headers.isEmpty()) {
                JSONObject jo = new JSONObject();
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getKey() == null || e.getValue() == null) continue;
                    String k = e.getKey().trim();
                    if (k.isEmpty()) continue;
                    jo.put(k, e.getValue());
                }
                if (jo.length() > 0) {
                    sb.append("&headers=").append(URLEncoder.encode(jo.toString(), "UTF-8"));
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            return url;
        }
    }

    private static void handleRelay(Socket client, String target, Map<String, String> headers) {
        OutputStream out = null;
        HttpURLConnection conn = null;
        try {
            out = client.getOutputStream();
            client.setSoTimeout(0);
            String urlParam = null, headersParam = null;
            int q = target.indexOf('?');
            if (q >= 0) {
                for (String kv : target.substring(q + 1).split("&")) {
                    int eq = kv.indexOf('=');
                    if (eq <= 0) continue;
                    String k = URLDecoder.decode(kv.substring(0, eq), "UTF-8");
                    String v = URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
                    if ("url".equals(k)) urlParam = v;
                    else if ("headers".equals(k)) headersParam = v;
                }
            }
            if (urlParam == null || (!urlParam.startsWith("http://") && !urlParam.startsWith("https://"))) {
                reply(out, 400, "text/plain", "bad relay url".getBytes("UTF-8"), true);
                return;
            }
            JSONObject extraHeaders = null;
            if (headersParam != null && !headersParam.isEmpty()) {
                try {
                    extraHeaders = new JSONObject(headersParam);
                } catch (Throwable ignored) {
                }
            }
            String range = headers.get("range");
            String cur = urlParam;
            int code = 0;
            for (int hop = 0; hop < 6; hop++) {
                conn = (HttpURLConnection) new URL(cur).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestMethod("GET");
                boolean hasUa = false;
                if (extraHeaders != null) {
                    java.util.Iterator<String> it = extraHeaders.keys();
                    while (it.hasNext()) {
                        String hk = it.next();
                        String hv = extraHeaders.optString(hk, "");
                        if (hk.equalsIgnoreCase("host") || hk.equalsIgnoreCase("content-length")
                                || hk.equalsIgnoreCase("connection")) continue;
                        if (hk.equalsIgnoreCase("user-agent")) hasUa = true;
                        conn.setRequestProperty(hk, hv);
                    }
                }
                if (!hasUa) conn.setRequestProperty("User-Agent", Net.UA_DEFAULT);
                conn.setRequestProperty("Accept", "*/*");
                if (range != null && !range.isEmpty()) {
                    conn.setRequestProperty("Range", range);
                }
                conn.connect();
                code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null) break;
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                break;
            }
            if (conn == null) {
                reply(out, 502, "text/plain", "relay redirect failed".getBytes("UTF-8"), true);
                return;
            }
            String ctype = conn.getContentType();
            String lowerUrl = cur.toLowerCase(Locale.ROOT);
            boolean isM3u8 = (ctype != null && (ctype.toLowerCase(Locale.ROOT).contains("mpegurl")))
                    || lowerUrl.contains(".m3u8") || lowerUrl.contains("m3u8");
            InputStream in;
            try {
                in = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            } catch (Throwable t) {
                in = conn.getErrorStream();
            }
            if (code < 200 || code >= 300) {
                byte[] body = new byte[0];
                try {
                    if (in != null) {
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        byte[] b = new byte[4096];
                        int n;
                        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                        body = bo.toByteArray();
                    }
                } catch (Throwable ignored) {
                }
                reply(out, code, ctype == null ? "text/plain" : ctype, body, true);
                return;
            }
            if (in == null) {
                reply(out, 502, "text/plain", "empty upstream".getBytes("UTF-8"), true);
                return;
            }
            if (isM3u8) {
                /* m3u8 文本整体读入（限制 4MB），把分片/密钥/初始化段 URI 全改写成中继地址 */
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > 4 * 1024 * 1024) break;
                }
                in.close();
                String text = bo.toString("UTF-8");
                String rewritten = rewriteM3u8(text, cur, headersParam);
                byte[] rb = rewritten.getBytes("UTF-8");
                StringBuilder hb = new StringBuilder();
                hb.append("HTTP/1.1 200 OK\r\n");
                hb.append("Content-Type: application/vnd.apple.mpegurl; charset=utf-8\r\n");
                hb.append("Cache-Control: no-store\r\n");
                hb.append("Connection: close\r\n\r\n");
                out.write(hb.toString().getBytes("UTF-8"));
                out.write(rb);
                out.flush();
                return;
            }
            StringBuilder hb = new StringBuilder();
            hb.append(status(code)).append("\r\n");
            if (ctype != null) hb.append("Content-Type: ").append(ctype).append("\r\n");
            long cl = conn.getContentLengthLong();
            if (cl >= 0) hb.append("Content-Length: ").append(cl).append("\r\n");
            String cr = conn.getHeaderField("Content-Range");
            if (cr != null) hb.append("Content-Range: ").append(cr).append("\r\n");
            hb.append("Accept-Ranges: bytes\r\n");
            hb.append("Connection: close\r\n\r\n");
            out.write(hb.toString().getBytes("UTF-8"));
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
            try { in.close(); } catch (Throwable ignored) { }
        } catch (Throwable t) {
            try {
                if (out != null) reply(out, 502, "text/plain", ("relay error: " + t).getBytes("UTF-8"), true);
            } catch (Throwable ignored) {
            }
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) { }
        }
    }

    private static String rewriteM3u8(String text, String baseUrl, String headersParam) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length() + 256);
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (i > 0) sb.append('\n');
            String tr = line.trim();
            if (tr.isEmpty()) {
                sb.append(line);
                continue;
            }
            if (tr.startsWith("#")) {
                sb.append(rewriteUriAttrs(line, baseUrl, headersParam));
            } else {
                sb.append(wrapSegment(tr, baseUrl, headersParam));
            }
        }
        String out = sb.toString();
        /* 点播 m3u8 缺 #EXT-X-ENDLIST 时 FFmpeg/IJK 也会把它当直播流反复刷新；
           和 Exo 的 VodHlsParserFactory 一样补一行，让 IJK 兜底路径也按 VOD 收尾 */
        if (!out.contains("#EXT-X-STREAM-INF") && out.contains("#EXTINF")
                && !out.contains("#EXT-X-ENDLIST")) {
            if (!out.endsWith("\n")) out += "\n";
            out += "#EXT-X-ENDLIST\n";
        }
        return out;
    }

    private static String rewriteUriAttrs(String line, String baseUrl, String headersParam) {
        try {
            java.util.regex.Pattern p = java.util.regex.Pattern.compile("URI=\"([^\"]+)\"");
            java.util.regex.Matcher m = p.matcher(line);
            StringBuffer out = new StringBuffer();
            while (m.find()) {
                String uri = m.group(1);
                if (uri.startsWith("data:") || uri.startsWith("skd:")) {
                    m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(m.group(0)));
                    continue;
                }
                String abs = new URL(new URL(baseUrl), uri).toString();
                String wrapped = wrapSegment(abs, baseUrl, headersParam);
                m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement("URI=\"" + wrapped + "\""));
            }
            m.appendTail(out);
            return out.toString();
        } catch (Throwable t) {
            return line;
        }
    }

    private static String wrapSegment(String seg, String baseUrl, String headersParam) {
        try {
            String abs = new URL(new URL(baseUrl), seg).toString();
            int p = port();
            if (p <= 0) return abs;
            String u = "http://127.0.0.1:" + p + "/relay?url=" + URLEncoder.encode(abs, "UTF-8");
            if (headersParam != null && !headersParam.isEmpty()) {
                u += "&headers=" + URLEncoder.encode(headersParam, "UTF-8");
            }
            return u;
        } catch (Throwable t) {
            return seg;
        }
    }

    /* ============================ /proxy 蜘蛛代理 ============================ */

    private static void handleSpiderProxy(Socket s, String method, String target,
                                          Map<String, String> headers) throws Exception {
        String range = headers.get("range");
        int q = target.indexOf('?');
        String path = q < 0 ? target : target.substring(0, q);
        if (!path.equals("/proxy") && !path.startsWith("/proxy/")) {
            reply(s.getOutputStream(), 404, "text/plain", "not found".getBytes("UTF-8"), true);
            return;
        }
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            reply(s.getOutputStream(), 405, "text/plain", "method not allowed".getBytes("UTF-8"), true);
            return;
        }
        HashMap<String, String> params = new HashMap<>();
        if (q >= 0) {
            for (String kv : target.substring(q + 1).split("&")) {
                if (kv.isEmpty()) continue;
                int eq = kv.indexOf('=');
                String k = URLDecoder.decode(eq < 0 ? kv : kv.substring(0, eq), "UTF-8");
                String v = eq < 0 ? "" : URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
                params.put(k, v);
            }
        }
        if (range != null && !range.isEmpty() && !params.containsKey("range")) {
            params.put("range", range);
        }
        /* 与 FongMi 的 Server/Proxy 一致：把请求头也并进参数（部分 spider 的 do=danmu/网盘代理会读） */
        if (headers != null) for (Map.Entry<String, String> he : headers.entrySet()) {
            if (he.getKey() != null && he.getValue() != null) params.putIfAbsent(he.getKey().toLowerCase(), he.getValue());
        }
        Object[] res;
        try {
            res = SpiderHost.proxyHandle(params);
        } catch (Throwable t) {
            res = null;
        }
        OutputStream out = s.getOutputStream();
        if (res == null || res.length == 0) {
            reply(out, 500, "text/plain", "proxy returned null".getBytes("UTF-8"), true);
            return;
        }
        int code = 200;
        String mime = "application/octet-stream";
        Object body = null;
        for (Object o : res) {
            if (o instanceof Integer) code = (Integer) o;
            else if (o instanceof String && mime.equals("application/octet-stream")) mime = (String) o;
            else if (o instanceof InputStream) body = o;
            else if (o instanceof byte[]) body = new ByteArrayInputStream((byte[]) o);
            else if (o != null) body = o;
        }
        if (body == null) {
            reply(out, 500, "text/plain", "proxy returned no body".getBytes("UTF-8"), true);
            return;
        }
        InputStream bin = body instanceof InputStream ? (InputStream) body
                : new ByteArrayInputStream(String.valueOf(body).getBytes("UTF-8"));
        long len = bin instanceof ByteArrayInputStream ? ((ByteArrayInputStream) bin).available() : -1;

        StringBuilder hb = new StringBuilder();
        hb.append(code >= 200 && code < 600 ? status(code) : "HTTP/1.1 200 OK").append("\r\n");
        hb.append("Content-Type: ").append(mime).append("\r\n");
        if (len >= 0) hb.append("Content-Length: ").append(len).append("\r\n");
        hb.append("Accept-Ranges: bytes\r\n");
        hb.append("Connection: close\r\n\r\n");
        out.write(hb.toString().getBytes("UTF-8"));
        if ("GET".equals(method)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = bin.read(buf)) > 0) out.write(buf, 0, n);
        }
        out.flush();
        bin.close();
    }

    /* ============================ CONNECT 隧道（DoH） ============================ */

    private static void handleConnect(Socket client, String target) throws Exception {
        String host = target;
        int p = 443;
        int colon = target.lastIndexOf(':');
        if (colon > 0) {
            host = target.substring(0, colon);
            try {
                p = Integer.parseInt(target.substring(colon + 1));
            } catch (Throwable ignored) {
            }
        }
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        Socket upstream = new Socket();
        try {
            openUpstream(upstream, host, p, 12000);
        } catch (Throwable t) {
            try { upstream.close(); } catch (Throwable ignored) { }
            reply(client.getOutputStream(), 502, "text/plain", "connect failed".getBytes("UTF-8"), true);
            return;
        }
        try {
            client.setSoTimeout(0);
            upstream.setSoTimeout(0);
            OutputStream co = client.getOutputStream();
            co.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes("UTF-8"));
            co.flush();
            pumpTunnel(client, upstream);
        } finally {
            try { upstream.close(); } catch (Throwable ignored) { }
        }
    }

    /** 两个方向各一条线程透传；当前线程走 upstream→client */
    private static void pumpTunnel(final Socket client, final Socket upstream) {
        final InputStream cin;
        final OutputStream uout;
        try {
            cin = client.getInputStream();
            uout = upstream.getOutputStream();
        } catch (Throwable t) {
            return;
        }
        Thread up = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    InputStream uin = upstream.getInputStream();
                    OutputStream cout = client.getOutputStream();
                    pump(uin, cout);
                } catch (Throwable ignored) {
                } finally {
                    try { upstream.shutdownOutput(); } catch (Throwable ignored) { }
                    try { client.shutdownOutput(); } catch (Throwable ignored) { }
                }
            }
        }, "possi-proxy-up");
        up.setDaemon(true);
        up.start();
        try {
            OutputStream cout = client.getOutputStream();
            pump(cin, uout);
            try { cout.flush(); } catch (Throwable ignored) { }
        } catch (Throwable ignored) {
        } finally {
            try { uout.flush(); } catch (Throwable ignored) { }
        }
    }

    /* ============================ 普通 HTTP 代理转发 ============================ */

    private static void handleForward(Socket client, InputStream cin, String method, String target,
                                      String headerText, Map<String, String> headers) throws Exception {
        URI uri;
        try {
            uri = URI.create(target);
        } catch (Throwable t) {
            reply(client.getOutputStream(), 400, "text/plain", "bad uri".getBytes("UTF-8"), true);
            return;
        }
        String host = uri.getHost();
        if (host == null) {
            reply(client.getOutputStream(), 400, "text/plain", "bad host".getBytes("UTF-8"), true);
            return;
        }
        boolean tls = "https".equalsIgnoreCase(uri.getScheme());
        int p = uri.getPort() > 0 ? uri.getPort() : (tls ? 443 : 80);
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) path = "/";
        if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();

        Socket upstream = new Socket();
        try {
            openUpstream(upstream, host, p, 12000);
        } catch (Throwable t) {
            try { upstream.close(); } catch (Throwable ignored) { }
            reply(client.getOutputStream(), 502, "text/plain", "upstream failed".getBytes("UTF-8"), true);
            return;
        }
        try {
            client.setSoTimeout(0);
            upstream.setSoTimeout(0);
            OutputStream uout = upstream.getOutputStream();

            StringBuilder hb = new StringBuilder();
            hb.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            boolean hasHost = false;
            if (!headerText.isEmpty()) {
                for (String line : headerText.split("\r\n")) {
                    if (line.isEmpty()) continue;
                    int idx = line.indexOf(':');
                    if (idx <= 0) continue;
                    String name = line.substring(0, idx).trim();
                    String low = name.toLowerCase(Locale.ROOT);
                    if (low.equals("proxy-connection") || low.equals("connection")) continue;
                    if (low.equals("host")) hasHost = true;
                    hb.append(line).append("\r\n");
                }
            }
            if (!hasHost) {
                hb.append("Host: ").append(host);
                if (p != (tls ? 443 : 80)) hb.append(':').append(p);
                hb.append("\r\n");
            }
            hb.append("Connection: close\r\n\r\n");
            uout.write(hb.toString().getBytes("UTF-8"));

            /* 请求体：Content-Length 直传；chunked 逐块转发 */
            String cl = headers.get("content-length");
            String te = headers.get("transfer-encoding");
            if ("chunked".equalsIgnoreCase(te)) {
                copyChunked(cin, uout);
            } else if (cl != null) {
                long left;
                try {
                    left = Long.parseLong(cl.trim());
                } catch (Throwable t) {
                    left = 0;
                }
                byte[] buf = new byte[16384];
                while (left > 0) {
                    int n = cin.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n <= 0) break;
                    uout.write(buf, 0, n);
                    left -= n;
                }
            }
            uout.flush();

            InputStream uin = upstream.getInputStream();
            OutputStream cout = client.getOutputStream();
            pump(uin, cout);
            cout.flush();
        } finally {
            try { upstream.close(); } catch (Throwable ignored) { }
        }
    }

    private static void openUpstream(Socket sock, String host, int p, int timeoutMs) throws Exception {
        if (!"off".equals(Doh.modeValue()) && !Doh.isIpLiteral(host)) {
            Doh.connectDirect(sock, host, p, timeoutMs);
        } else {
            sock.connect(new InetSocketAddress(host, p), timeoutMs);
        }
    }

    /* ============================ 小工具 ============================ */

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int state = 0;
        while (true) {
            int c = in.read();
            if (c < 0) {
                if (bo.size() == 0) return null;
                break;
            }
            bo.write(c);
            if (bo.size() > 65536) break;
            if (state == 0 && c == '\r') state = 1;
            else if (state == 1 && c == '\n') state = 2;
            else if (state == 2 && c == '\r') state = 3;
            else if (state == 3 && c == '\n') break;
            else state = (c == '\r') ? 1 : 0;
        }
        return new String(bo.toByteArray(), "ISO-8859-1");
    }

    private static Map<String, String> parseHeaders(String headerText) {
        Map<String, String> m = new HashMap<>();
        if (headerText == null || headerText.isEmpty()) return m;
        for (String line : headerText.split("\r\n")) {
            int idx = line.indexOf(':');
            if (idx <= 0) continue;
            m.put(line.substring(0, idx).trim().toLowerCase(Locale.ROOT),
                    line.substring(idx + 1).trim());
        }
        return m;
    }

    private static void copyChunked(InputStream in, OutputStream out) throws IOException {
        while (true) {
            String line = readLine(in);
            if (line == null) return;
            out.write((line + "\r\n").getBytes("ISO-8859-1"));
            String sz = line;
            int semi = sz.indexOf(';');
            if (semi >= 0) sz = sz.substring(0, semi);
            long n;
            try {
                n = Long.parseLong(sz.trim(), 16);
            } catch (Throwable t) {
                return;
            }
            if (n == 0) {
                /* trailer 原样透传到空行 */
                while (true) {
                    String tl = readLine(in);
                    if (tl == null || tl.isEmpty()) break;
                    out.write((tl + "\r\n").getBytes("ISO-8859-1"));
                }
                out.write("\r\n".getBytes("ISO-8859-1"));
                out.flush();
                return;
            }
            byte[] buf = new byte[16384];
            long left = n;
            while (left > 0) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (r <= 0) return;
                out.write(buf, 0, r);
                left -= r;
            }
            String crlf = readLine(in);
            out.write("\r\n".getBytes("ISO-8859-1"));
            if (crlf == null) return;
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int prev = -1;
        while (true) {
            int c = in.read();
            if (c < 0) break;
            if (c == '\n') break;
            if (c != '\r') bo.write(c);
            prev = c;
        }
        if (prev == -1 && bo.size() == 0) return null;
        return new String(bo.toByteArray(), "ISO-8859-1");
    }

    /** 双向任一端断开就结束；单 buffer 16K 就够，4K 代理不成为瓶颈 */
    private static void pump(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            out.flush();
        }
    }

    private static void reply(OutputStream out, int code, String mime, byte[] body, boolean close) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append(status(code)).append("\r\n");
        sb.append("Content-Type: ").append(mime).append("\r\n");
        sb.append("Content-Length: ").append(body.length).append("\r\n");
        if (close) sb.append("Connection: close\r\n");
        sb.append("\r\n");
        out.write(sb.toString().getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    private static String status(int code) {
        String reason;
        switch (code) {
            case 200: reason = "OK"; break;
            case 206: reason = "Partial Content"; break;
            case 400: reason = "Bad Request"; break;
            case 404: reason = "Not Found"; break;
            case 405: reason = "Method Not Allowed"; break;
            case 500: reason = "Internal Server Error"; break;
            case 502: reason = "Bad Gateway"; break;
            default: reason = "OK"; break;
        }
        return "HTTP/1.1 " + code + " " + reason;
    }
}
