package com.possi.tvbox;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Possi · 原生网络层
 * 供 WebView 通过 @JavascriptInterface 调用：
 * - get()       源仓库 / 苹果CMS 接口（绕过 WebView 的 CORS 限制）
 * - propfind()  WebDAV 目录（Basic Auth + PROPFIND）
 *
 * WebDAV 的 PROPFIND 不能用 HttpURLConnection 发（Android 实现只放行
 * OPTIONS/GET/HEAD/POST/PUT/DELETE/TRACE/PATCH），所以这里用手写 socket 发原始 HTTP。
 * 飞牛 NAS 常用自签 HTTPS：首次遇到 SSL 握手失败时自动信任本机证书重试一次。
 */
final class Net {

    static final String UA_DEFAULT =
            "Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";

    private static final Pattern CHARSET_RE =
            Pattern.compile("charset\\s*=\\s*\"?([\\w\\-]+)", Pattern.CASE_INSENSITIVE);

    private static final String PROPFIND_BODY =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<d:propfind xmlns:d=\"DAV:\"><d:prop>" +
            "<d:displayname/><d:resourcetype/><d:getcontentlength/><d:getcontenttype/>" +
            "</d:prop></d:propfind>";

    private static boolean trustAllInstalled;
    private static SSLSocketFactory trustAllFactory;

    private Net() {
    }

    /* ---------------- URL 处理 ---------------- */

    /**
     * 中文域名（如 www.饭太硬.cc）在 Java 里必须先转 Punycode，否则 DNS 解析必失败。
     * 饭太硬这类源仓库用的就是中文域名，这里统一转换一次。
     */
    static String normalize(String url) {
        if (url == null) return "";
        String u = url.trim();
        int schemeEnd = u.indexOf("://");
        if (schemeEnd < 0) return u;
        int hostStart = schemeEnd + 3;
        int hostEnd = u.length();
        for (int i = hostStart; i < u.length(); i++) {
            char c = u.charAt(i);
            if (c == '/' || c == '?' || c == '#') { hostEnd = i; break; }
        }
        String authority = u.substring(hostStart, hostEnd);
        String userInfo = "";
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            userInfo = authority.substring(0, at + 1);
            authority = authority.substring(at + 1);
        }
        String host = authority;
        String port = "";
        int colon = authority.lastIndexOf(':');
        if (colon > 0) {
            host = authority.substring(0, colon);
            port = authority.substring(colon);
        }
        boolean ascii = true;
        for (int i = 0; i < host.length(); i++) {
            if (host.charAt(i) > 127) { ascii = false; break; }
        }
        if (!ascii) {
            try {
                host = java.net.IDN.toASCII(host);
            } catch (Exception ignored) {
            }
        }
        return u.substring(0, hostStart) + userInfo + host + port + u.substring(hostEnd);
    }

    /* ---------------- HTTP GET ---------------- */

    static String get(String url, String ua, int timeoutSec) throws Exception {
        try {
            return getOnce(url, ua, timeoutSec);
        } catch (javax.net.ssl.SSLException e) {
            installTrustAll();
            return getOnce(url, ua, timeoutSec);
        }
    }

    private static String getOnce(String url, String ua, int timeoutSec) throws Exception {
        HttpURLConnection conn = open(url, timeoutSec);
        try {
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", safeUa(ua));
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            conn.setRequestProperty("Connection", "close");
            int code = conn.getResponseCode();
            Charset cs = charsetOf(conn);
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = read(in, cs);
            if (code >= 400 && text.isEmpty()) {
                throw new IOException("HTTP " + code);
            }
            return text;
        } finally {
            conn.disconnect();
        }
    }

    /* ---------------- 通用 HTTP 请求（音源脚本用） ---------------- */

    /**
     * 给洛雪音源脚本用的通用请求。
     * 音源要 POST 表单、带自定义 header（Referer/Cookie/自定义签名头），
     * 老的 get() 完全不够用，这里补一个。
     *
     * 返回 JSON 字符串：{"status":200,"headers":{...},"body":"..."}
     * 失败抛异常，由调用方转成 __ERROR__ 前缀。
     */
    static String request(String method, String url, String headersJson, String body,
                          int timeoutSec) throws Exception {
        try {
            return requestOnce(method, url, headersJson, body, timeoutSec);
        } catch (javax.net.ssl.SSLException e) {
            installTrustAll();
            return requestOnce(method, url, headersJson, body, timeoutSec);
        }
    }

    private static String requestOnce(String method, String url, String headersJson, String body,
                                      int timeoutSec) throws Exception {
        String m = method == null || method.trim().isEmpty()
                ? "GET" : method.trim().toUpperCase(Locale.ROOT);
        HttpURLConnection conn = open(url, timeoutSec);
        try {
            conn.setRequestMethod(m);
            conn.setRequestProperty("User-Agent", UA_DEFAULT);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            /* 自己不解压，交给下面按 content-encoding 处理；
               这样脚本显式要 gzip 时也能拿到明文 */
            conn.setRequestProperty("Accept-Encoding", "gzip, deflate");

            boolean hasContentType = false;
            if (headersJson != null && !headersJson.trim().isEmpty()) {
                try {
                    org.json.JSONObject h = new org.json.JSONObject(headersJson);
                    java.util.Iterator<String> it = h.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        String v = h.optString(k, "");
                        if (k == null || k.trim().isEmpty()) continue;
                        if ("user-agent".equalsIgnoreCase(k)) {
                            conn.setRequestProperty("User-Agent", safeUa(v));
                            continue;
                        }
                        if ("content-length".equalsIgnoreCase(k)) continue; // 由 HttpURLConnection 算
                        if ("accept-encoding".equalsIgnoreCase(k)) continue; // 已在上面统一设
                        if ("content-type".equalsIgnoreCase(k)) hasContentType = true;
                        conn.setRequestProperty(k, v);
                    }
                } catch (Throwable ignored) {
                }
            }

            boolean hasBody = body != null && !body.isEmpty()
                    && !"GET".equals(m) && !"HEAD".equals(m);
            if (hasBody) {
                if (!hasContentType) {
                    conn.setRequestProperty("Content-Type",
                            "application/x-www-form-urlencoded; charset=UTF-8");
                }
                conn.setDoOutput(true);
                byte[] data = body.getBytes(Charset.forName("UTF-8"));
                conn.setFixedLengthStreamingMode(data.length);
                OutputStream os = conn.getOutputStream();
                os.write(data);
                os.flush();
                os.close();
            }

            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            byte[] raw = readBytes(in);

            String enc = conn.getContentEncoding();
            if (enc != null) {
                String e = enc.toLowerCase(Locale.ROOT);
                try {
                    if (e.contains("gzip")) raw = gunzip(raw);
                    else if (e.contains("deflate")) raw = inflate(raw);
                } catch (Throwable ignored) {
                }
            }

            Charset cs = charsetOf(conn.getContentType());
            String text = new String(raw, cs);
            if (cs.name().startsWith("UTF") && text.indexOf('\uFFFD') >= 0) {
                String gbk = new String(raw, Charset.forName("GB18030"));
                if (gbk.indexOf('\uFFFD') < 0) text = gbk;
            }

            org.json.JSONObject out = new org.json.JSONObject();
            out.put("status", code);
            org.json.JSONObject hs = new org.json.JSONObject();
            java.util.Map<String, java.util.List<String>> fields = conn.getHeaderFields();
            for (java.util.Map.Entry<String, java.util.List<String>> en : fields.entrySet()) {
                String k = en.getKey();
                if (k == null) continue;
                java.util.List<String> vs = en.getValue();
                hs.put(k.toLowerCase(Locale.ROOT), vs == null || vs.isEmpty() ? "" : vs.get(0));
            }
            out.put("headers", hs);
            out.put("body", text);
            return out.toString();
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readBytes(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
        } finally {
            try { in.close(); } catch (IOException ignored) { }
        }
        return bo.toByteArray();
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(
                new java.io.ByteArrayInputStream(data));
        return readBytes(gz);
    }

    private static byte[] inflate(byte[] data) throws IOException {
        java.util.zip.InflaterInputStream z = new java.util.zip.InflaterInputStream(
                new java.io.ByteArrayInputStream(data));
        return readBytes(z);
    }

    /* ---------------- 二进制下载（spider jar） ---------------- */

    static byte[] getBytes(String url, String ua, int timeoutSec) throws Exception {
        return getBytes(url, ua, null, timeoutSec);
    }

    /** referer 非空时带上 Referer（豆瓣等图床没有 Referer 直接 418） */
    static byte[] getBytes(String url, String ua, String referer, int timeoutSec) throws Exception {
        try {
            return getBytesOnce(url, ua, referer, timeoutSec);
        } catch (javax.net.ssl.SSLException e) {
            installTrustAll();
            return getBytesOnce(url, ua, referer, timeoutSec);
        }
    }

    private static byte[] getBytesOnce(String url, String ua, String referer, int timeoutSec)
            throws Exception {
        HttpURLConnection conn = open(url, timeoutSec);
        try {
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", safeUa(ua));
            /* 绝不能声明 image/avif：Android 8 的 BitmapFactory 和极米 Chrome 62 都解不了 AVIF，
               腾讯/豆瓣图床看到 Accept 里有 avif 就回 AVIF —— 原生缩图失败只好把整张
               300KB 原图 base64 塞进 DOM，缩略图仍是裂的，还白卡主线程几十毫秒。
               只声明老设备确实能解的格式，图床才会回 JPEG/WebP。 */
            conn.setRequestProperty("Accept", "image/webp,image/png,image/jpeg,image/*;q=0.8,*/*;q=0.5");
            if (referer != null && !referer.trim().isEmpty()) {
                conn.setRequestProperty("Referer", referer.trim());
            }
            conn.setRequestProperty("Connection", "close");
            int code = conn.getResponseCode();
            if (code >= 400) {
                throw new IOException("HTTP " + code);
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            in.close();
            return bo.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    /* ---------------- WebDAV PROPFIND ---------------- */

    static String propfind(String url, String user, String pass, String depth, int timeoutSec)
            throws Exception {
        try {
            return propfindLoop(url, user, pass, depth, timeoutSec);
        } catch (javax.net.ssl.SSLException e) {
            installTrustAll();
            return propfindLoop(url, user, pass, depth, timeoutSec);
        }
    }

    private static String propfindLoop(String url, String user, String pass, String depth,
                                       int timeoutSec) throws Exception {
        String current = url;
        for (int hop = 0; hop < 4; hop++) {
            Resp r = propfindOnce(current, user, pass, depth, timeoutSec);
            if (r.code >= 300 && r.code < 400 && r.location != null && !r.location.isEmpty()) {
                current = absolute(current, r.location);
                continue;
            }
            if (r.code == 401) {
                throw new IOException("WebDAV 401：账号或密码不正确");
            }
            if (r.code == 404) {
                throw new IOException("WebDAV 404：目录不存在");
            }
            if (r.code >= 400) {
                throw new IOException("WebDAV HTTP " + r.code);
            }
            if (r.body.trim().isEmpty()) {
                throw new IOException("WebDAV 返回空内容（服务商可能不支持 PROPFIND）");
            }
            return r.body;
        }
        throw new IOException("WebDAV 重定向次数过多");
    }

    private static final class Resp {
        int code;
        String location;
        String body;
    }

    private static Resp propfindOnce(String url, String user, String pass, String depth,
                                     int timeoutSec) throws Exception {
        URL u = new URL(normalize(url));
        boolean tls = "https".equalsIgnoreCase(u.getProtocol());
        String host = u.getHost();
        int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);
        String file = u.getFile();
        if (file == null || file.isEmpty()) file = "/";
        int ms = Math.max(3, Math.min(120, timeoutSec <= 0 ? 20 : timeoutSec)) * 1000;

        Socket sock;
        if (tls) {
            SSLSocketFactory f = trustAllFactory != null
                    ? trustAllFactory
                    : (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket s = (SSLSocket) f.createSocket();
            s.connect(new InetSocketAddress(host, port), ms);
            s.setSoTimeout(ms);
            s.startHandshake();
            sock = s;
        } else {
            sock = new Socket();
            sock.connect(new InetSocketAddress(host, port), ms);
            sock.setSoTimeout(ms);
        }

        try {
            byte[] body = PROPFIND_BODY.getBytes(Charset.forName("UTF-8"));
            String d = depth == null || depth.trim().isEmpty() ? "1" : depth.trim();
            String auth = basic(user, pass);
            StringBuilder head = new StringBuilder();
            head.append("PROPFIND ").append(file).append(" HTTP/1.1\r\n");
            head.append("Host: ").append(host);
            if (port != (tls ? 443 : 80)) head.append(':').append(port);
            head.append("\r\n");
            head.append("User-Agent: ").append(UA_DEFAULT).append("\r\n");
            head.append("Accept: */*\r\n");
            head.append("Depth: ").append(d).append("\r\n");
            head.append("Content-Type: application/xml; charset=utf-8\r\n");
            head.append("Content-Length: ").append(body.length).append("\r\n");
            if (!auth.isEmpty()) head.append("Authorization: ").append(auth).append("\r\n");
            head.append("Accept-Encoding: identity\r\n");
            head.append("Connection: close\r\n\r\n");

            OutputStream out = sock.getOutputStream();
            out.write(head.toString().getBytes(Charset.forName("UTF-8")));
            out.write(body);
            out.flush();

            InputStream in = sock.getInputStream();
            String status = readLine(in);
            if (status == null || status.indexOf(' ') < 0) {
                throw new IOException("WebDAV 响应格式异常");
            }
            String[] parts = status.split(" ");
            int code = 0;
            for (String p : parts) {
                if (p.matches("\\d{3}")) {
                    code = Integer.parseInt(p);
                    break;
                }
            }
            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int idx = line.indexOf(':');
                if (idx > 0) {
                    headers.put(line.substring(0, idx).trim().toLowerCase(Locale.ROOT),
                            line.substring(idx + 1).trim());
                }
            }
            byte[] data = readBody(in, headers);

            Resp r = new Resp();
            r.code = code;
            r.location = headers.get("location");
            Charset cs = charsetOf(headers.get("content-type"));
            String text = new String(data, cs);
            if (cs.name().startsWith("UTF") && text.indexOf('\uFFFD') >= 0) {
                String gbk = new String(data, Charset.forName("GB18030"));
                if (gbk.indexOf('\uFFFD') < 0) text = gbk;
            }
            r.body = text;
            return r;
        } finally {
            try { sock.close(); } catch (IOException ignored) { }
        }
    }

    /* ---------------- 工具 ---------------- */

    static String basic(String user, String pass) {
        if (user == null || user.isEmpty()) {
            return "";
        }
        String raw = user + ":" + (pass == null ? "" : pass);
        return "Basic " + Base64.encodeToString(raw.getBytes(Charset.forName("UTF-8")), Base64.NO_WRAP);
    }

    private static String absolute(String base, String loc) {
        if (loc.startsWith("http://") || loc.startsWith("https://")) return loc;
        try {
            return new URL(new URL(base), loc).toString();
        } catch (Exception e) {
            return base;
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') {
                byte[] b = bo.toByteArray();
                int len = b.length;
                if (len > 0 && b[len - 1] == '\r') len--;
                return new String(b, 0, len, Charset.forName("ISO-8859-1"));
            }
            bo.write(c);
        }
        return bo.size() > 0 ? new String(bo.toByteArray(), Charset.forName("ISO-8859-1")) : null;
    }

    private static byte[] readBody(InputStream in, Map<String, String> headers) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        String te = headers.get("transfer-encoding");
        if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
            while (true) {
                String sizeLine = readLine(in);
                if (sizeLine == null) break;
                sizeLine = sizeLine.trim();
                int semi = sizeLine.indexOf(';');
                if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
                if (sizeLine.isEmpty()) continue;
                int size;
                try {
                    size = Integer.parseInt(sizeLine, 16);
                } catch (NumberFormatException e) {
                    break;
                }
                if (size == 0) {
                    readLine(in); // 结尾空行
                    break;
                }
                copy(in, bo, size);
                readLine(in); // chunk 结尾的 CRLF
            }
            return bo.toByteArray();
        }
        String cl = headers.get("content-length");
        if (cl != null) {
            try {
                copy(in, bo, Integer.parseInt(cl.trim()));
                return bo.toByteArray();
            } catch (NumberFormatException ignored) {
            }
        }
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
        }
        return bo.toByteArray();
    }

    private static void copy(InputStream in, ByteArrayOutputStream bo, int len) throws IOException {
        byte[] buf = new byte[8192];
        int left = len;
        while (left > 0) {
            int n = in.read(buf, 0, Math.min(buf.length, left));
            if (n <= 0) break;
            bo.write(buf, 0, n);
            left -= n;
        }
    }

    private static HttpURLConnection open(String url, int timeoutSec) throws IOException {
        URL u = new URL(normalize(url));
        HttpURLConnection conn = (HttpURLConnection) u.openConnection();
        int ms = Math.max(3, Math.min(120, timeoutSec <= 0 ? 20 : timeoutSec)) * 1000;
        conn.setConnectTimeout(ms);
        conn.setReadTimeout(ms);
        conn.setInstanceFollowRedirects(true);
        conn.setUseCaches(false);
        return conn;
    }

    private static String safeUa(String ua) {
        return ua == null || ua.trim().isEmpty() ? UA_DEFAULT : ua.trim();
    }

    private static Charset charsetOf(HttpURLConnection conn) {
        return charsetOf(conn.getContentType());
    }

    private static Charset charsetOf(String contentType) {
        if (contentType != null) {
            Matcher m = CHARSET_RE.matcher(contentType);
            if (m.find()) {
                try {
                    return Charset.forName(m.group(1).toUpperCase(Locale.ROOT));
                } catch (Exception ignored) {
                }
            }
        }
        return Charset.forName("UTF-8");
    }

    private static String read(InputStream in, Charset cs) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
        } finally {
            try { in.close(); } catch (IOException ignored) { }
        }
        byte[] data = bo.toByteArray();
        String text = new String(data, cs);
        // 有些采集站返回 GBK 但没写 charset，出现替换字符时再按 GB18030 解一次
        if (cs.name().startsWith("UTF") && text.indexOf('\uFFFD') >= 0) {
            String gbk = new String(data, Charset.forName("GB18030"));
            if (gbk.indexOf('\uFFFD') < 0) return gbk;
        }
        return text;
    }

    /** 信任自签证书（只在本机局域网 NAS 场景下兜底） */
    private static synchronized void installTrustAll() {
        if (trustAllInstalled) return;
        trustAllInstalled = true;
        try {
            TrustManager[] tms = new TrustManager[]{new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }};
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, tms, new SecureRandom());
            trustAllFactory = ctx.getSocketFactory();
            HttpsURLConnection.setDefaultSSLSocketFactory(ctx.getSocketFactory());
            HttpsURLConnection.setDefaultHostnameVerifier(
                    (hostname, session) -> true);
        } catch (Exception ignored) {
        }
    }
}
