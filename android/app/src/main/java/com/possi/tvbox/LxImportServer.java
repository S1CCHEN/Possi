package com.possi.tvbox;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * Possi · 音源扫码导入（局域网接收页）
 *
 * 电视上既没有文件管理器也不好打字，所以：电视画一个二维码，手机扫码打开
 * 一个上传页，选几个 .js 扔进去，电视立刻就能用。
 *
 * 和 RepoServer 的区别：
 * - 这个要收**文件**（几百 KB 到 1.4MB），所以 body 按字节读，
 *   不能用 BufferedReader 逐字符读（多字节会被切坏，而且大文件极慢）；
 * - 支持一次传多个（用户手里通常是一堆源）。
 *
 * 仍然只用 ServerSocket + 手写 HTTP，不引第三方库。
 */
public final class LxImportServer {

    private static final int[] PORTS = {8888, 8887, 8886, 8885, 8884};
    /** 单次上传总大小上限，防止手机那边传个大视频进来把电视撑爆 */
    private static final int MAX_BODY = 24 * 1024 * 1024;

    private static ServerSocket server;
    private static volatile boolean running;
    private static String currentUrl = "";

    private LxImportServer() {
    }

    static String currentUrl() {
        return currentUrl;
    }

    public static synchronized void start(final Context ctx, final WebView webView) {
        stop();
        final Handler main = new Handler(Looper.getMainLooper());
        final Context app = ctx.getApplicationContext();

        new Thread(new Runnable() {
            @Override
            public void run() {
                ServerSocket ss = null;
                int port = -1;
                for (int p : PORTS) {
                    try {
                        ss = new ServerSocket();
                        ss.setReuseAddress(true);
                        ss.bind(new InetSocketAddress(p));
                        port = p;
                        break;
                    } catch (Throwable e) {
                        try { if (ss != null) ss.close(); } catch (Throwable ignored) { }
                        ss = null;
                    }
                }
                if (ss == null) {
                    postJs(main, webView, "window.__possiLxScanError&&window.__possiLxScanError(" +
                            jsQuote("端口 8884-8888 都被占用了，重启一下应用再试") + ");");
                    return;
                }
                server = ss;
                running = true;
                String ip = lanIp(app);
                if (ip == null) {
                    postJs(main, webView, "window.__possiLxScanError&&window.__possiLxScanError(" +
                            jsQuote("没有连上局域网，先把电视和手机连到同一个 Wi-Fi") + ");");
                    stop();
                    return;
                }
                currentUrl = "http://" + ip + ":" + port + "/";
                postJs(main, webView, "window.__possiLxScan&&window.__possiLxScan(" +
                        jsQuote(currentUrl) + ");");

                while (running && !ss.isClosed()) {
                    Socket s = null;
                    try {
                        s = ss.accept();
                        handle(s, app, webView, main);
                    } catch (Throwable ignored) {
                    } finally {
                        try { if (s != null) s.close(); } catch (Throwable ignored) { }
                    }
                }
            }
        }, "possi-lx-import").start();
    }

    public static synchronized void stop() {
        running = false;
        currentUrl = "";
        if (server != null) {
            try { server.close(); } catch (Throwable ignored) { }
            server = null;
        }
    }

    /* ---------------- 请求处理 ---------------- */

    private static void handle(Socket s, Context ctx, WebView webView, Handler main)
            throws IOException {
        s.setSoTimeout(30000);
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();

        /* 请求行 + 头部按行读（都是 ASCII，安全） */
        String requestLine = readLine(in);
        if (requestLine == null) return;
        String[] parts = requestLine.split(" ");
        if (parts.length < 2) return;
        String method = parts[0];
        String path = parts[1];

        int contentLength = 0;
        String contentType = "";
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int idx = line.indexOf(':');
            if (idx <= 0) continue;
            String k = line.substring(0, idx).trim().toLowerCase(Locale.ROOT);
            String v = line.substring(idx + 1).trim();
            if ("content-length".equals(k)) {
                try { contentLength = Integer.parseInt(v); } catch (Exception ignored) { }
            } else if ("content-type".equals(k)) {
                contentType = v;
            }
        }

        if ("GET".equals(method) && (path.equals("/") || path.startsWith("/?"))) {
            respond(out, 200, "text/html; charset=utf-8", uploadPage());
            return;
        }

        if ("POST".equals(method) && path.startsWith("/upload")) {
            if (contentLength <= 0 || contentLength > MAX_BODY) {
                respond(out, 200, "text/html; charset=utf-8",
                        resultPage("文件太大", "单次上传请控制在 24MB 以内。"));
                return;
            }
            byte[] body = readBytes(in, contentLength);
            List<String[]> saved = new ArrayList<>();   // [id, name]
            String err = "";

            if (contentType.toLowerCase(Locale.ROOT).contains("multipart/form-data")) {
                String boundary = boundaryOf(contentType);
                if (boundary == null) {
                    err = "上传格式不认识（缺少 boundary）";
                } else {
                    List<Part> parts2 = parseMultipart(body, boundary);
                    for (Part p : parts2) {
                        if (p.fileName == null || p.data == null) continue;
                        if (!p.fileName.toLowerCase(Locale.ROOT).endsWith(".js")) continue;
                        String code = new String(p.data, Charset.forName("UTF-8"));
                        /* 优先用脚本声明的 @name，扫出来的名字比文件名清楚 */
                        String meta = LxStore.metaName(code);
                        String base = meta.isEmpty() ? p.fileName : meta;
                        String id = LxStore.newId(ctx, base);
                        if (LxStore.save(ctx, id, code)) {
                            LxStore.setName(ctx, id, meta.isEmpty()
                                    ? p.fileName.replaceAll("\\.[^.]+$", "") : meta);
                            LxStore.setEnabled(ctx, id, true);
                            saved.add(new String[]{id, p.fileName});
                        }
                    }
                    if (saved.isEmpty() && err.isEmpty()) {
                        err = "没有收到 .js 文件（只认洛雪音源的 js 脚本）";
                    }
                }
            } else {
                err = "请用网页里的选择框上传";
            }

            if (!saved.isEmpty()) {
                /* 通知页面刷新音源列表 */
                StringBuilder arr = new StringBuilder("[");
                for (int i = 0; i < saved.size(); i++) {
                    if (i > 0) arr.append(',');
                    arr.append("{\"id\":").append(jsQuote(saved.get(i)[0]))
                       .append(",\"name\":").append(jsQuote(saved.get(i)[1])).append('}');
                }
                arr.append(']');
                postJs(main, webView, "window.__possiLxImported&&window.__possiLxImported(" +
                        jsQuote(arr.toString()) + ");");
                respond(out, 200, "text/html; charset=utf-8",
                        resultPage("已导入 " + saved.size() + " 个音源",
                                "电视上会自动重新加载，可以直接关掉这个页面。"));
            } else {
                respond(out, 200, "text/html; charset=utf-8",
                        resultPage("没导进去", err.isEmpty() ? "文件里没有可用内容。" : err));
            }
            return;
        }

        respond(out, 404, "text/plain; charset=utf-8", "not found");
    }

    /* ---------------- multipart 解析 ---------------- */

    private static final class Part {
        String fileName;
        byte[] data;
    }

    private static String boundaryOf(String contentType) {
        int i = contentType.toLowerCase(Locale.ROOT).indexOf("boundary=");
        if (i < 0) return null;
        String b = contentType.substring(i + 9).trim();
        int semi = b.indexOf(';');
        if (semi >= 0) b = b.substring(0, semi);
        b = b.trim();
        if (b.startsWith("\"") && b.endsWith("\"") && b.length() > 1) {
            b = b.substring(1, b.length() - 1);
        }
        return b.isEmpty() ? null : b;
    }

    /**
     * 极简 multipart 解析。只关心 filename 和内容，其他字段忽略。
     * 按字节切，不转字符串 —— 脚本里有中文注释，转错了会写坏文件。
     */
    private static List<Part> parseMultipart(byte[] body, String boundary) {
        List<Part> out = new ArrayList<>();
        byte[] dash = ("--" + boundary).getBytes(Charset.forName("ISO-8859-1"));
        byte[] crlf = {'\r', '\n'};

        int pos = indexOf(body, dash, 0);
        while (pos >= 0) {
            int headStart = pos + dash.length;
            /* 结尾是 "--" 表示结束 */
            if (headStart + 1 < body.length && body[headStart] == '-' && body[headStart + 1] == '-') {
                break;
            }
            /* 跳过 boundary 后面的 CRLF */
            int p = headStart;
            if (p + 1 < body.length && body[p] == '\r' && body[p + 1] == '\n') p += 2;

            int headEnd = indexOf(body, new byte[]{'\r', '\n', '\r', '\n'}, p);
            if (headEnd < 0) break;
            String head = new String(body, p, headEnd - p, Charset.forName("UTF-8"));

            int dataStart = headEnd + 4;
            int next = indexOf(body, dash, dataStart);
            if (next < 0) break;
            /* 内容末尾会多一个 CRLF */
            int dataEnd = next;
            if (dataEnd >= 2 && body[dataEnd - 2] == '\r' && body[dataEnd - 1] == '\n') {
                dataEnd -= 2;
            }
            if (dataEnd < dataStart) dataEnd = dataStart;

            String fileName = fileNameOf(head);
            if (fileName != null) {
                Part part = new Part();
                part.fileName = fileName;
                byte[] d = new byte[dataEnd - dataStart];
                System.arraycopy(body, dataStart, d, 0, d.length);
                part.data = d;
                out.add(part);
            }
            pos = next;
        }
        return out;
    }

    private static String fileNameOf(String head) {
        String low = head.toLowerCase(Locale.ROOT);
        int i = low.indexOf("filename=");
        if (i < 0) return null;
        String v = head.substring(i + 9).trim();
        if (v.startsWith("\"")) {
            int end = v.indexOf('"', 1);
            v = end > 0 ? v.substring(1, end) : v.substring(1);
        } else {
            int semi = v.indexOf(';');
            if (semi >= 0) v = v.substring(0, semi);
            v = v.trim();
        }
        /* 有些浏览器会带完整路径 */
        int slash = Math.max(v.lastIndexOf('/'), v.lastIndexOf('\\'));
        if (slash >= 0) v = v.substring(slash + 1);
        return v.isEmpty() ? null : v;
    }

    private static int indexOf(byte[] hay, byte[] needle, int from) {
        if (needle.length == 0) return -1;
        outer:
        for (int i = Math.max(0, from); i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    /* ---------------- 底层读写 ---------------- */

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
            if (bo.size() > 16384) break;   // 头部行不该这么长，防跑飞
        }
        return bo.size() > 0 ? new String(bo.toByteArray(), Charset.forName("ISO-8859-1")) : null;
    }

    private static byte[] readBytes(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int read = 0;
        while (read < len) {
            int n = in.read(buf, read, len - read);
            if (n <= 0) break;
            read += n;
        }
        if (read == len) return buf;
        byte[] out = new byte[read];
        System.arraycopy(buf, 0, out, 0, read);
        return out;
    }

    private static void respond(OutputStream out, int code, String type, String body)
            throws IOException {
        byte[] data = body.getBytes(Charset.forName("UTF-8"));
        String head = "HTTP/1.1 " + code + " " + (code == 200 ? "OK" : "Not Found") + "\r\n" +
                "Content-Type: " + type + "\r\n" +
                "Content-Length: " + data.length + "\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n\r\n";
        out.write(head.getBytes(Charset.forName("UTF-8")));
        out.write(data);
        out.flush();
    }

    private static void postJs(Handler main, final WebView webView, final String js) {
        if (webView == null) return;
        main.post(new Runnable() {
            @Override
            public void run() {
                try {
                    webView.evaluateJavascript(js, null);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static String jsQuote(String s) {
        try {
            return org.json.JSONObject.quote(s == null ? "" : s);
        } catch (Throwable e) {
            return "\"\"";
        }
    }

    /** 取本机局域网 IPv4（优先 wifi） */
    @SuppressWarnings("deprecation")
    private static String lanIp(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.isWifiEnabled()) {
                int ip = wm.getConnectionInfo().getIpAddress();
                if (ip != 0) {
                    String s = String.format("%d.%d.%d.%d",
                            ip & 0xff, (ip >> 8) & 0xff, (ip >> 16) & 0xff, (ip >> 24) & 0xff);
                    if (!s.startsWith("0.")) return s;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Enumeration<NetworkInterface> nifs = NetworkInterface.getNetworkInterfaces();
            for (NetworkInterface nif : Collections.list(nifs)) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                String nm = nif.getName() == null ? "" : nif.getName().toLowerCase(Locale.ROOT);
                if (nm.startsWith("rmnet") || nm.startsWith("tun") || nm.startsWith("p2p")) continue;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        String s = addr.getHostAddress();
                        if (s != null && !s.startsWith("127.")) return s;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /* ---------------- 页面 ---------------- */

    private static final String CSS =
            "*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}" +
            "body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;" +
            "background:#0b0b0d;color:#f2f2f4;font:16px/1.6 -apple-system,BlinkMacSystemFont," +
            "'PingFang SC','Microsoft YaHei',sans-serif;padding:24px}" +
            ".card{width:100%;max-width:480px;background:#141417;" +
            "border:1px solid rgba(255,255,255,.08);border-radius:20px;padding:28px 24px 24px}" +
            ".logo{display:inline-block;font-size:13px;font-weight:700;letter-spacing:.14em;" +
            "color:#0b0b0d;background:#63de33;border-radius:8px;padding:3px 9px;margin-bottom:18px}" +
            "h1{font-size:22px;margin:0 0 6px}" +
            ".sub{color:#9a9aa2;font-size:14px;margin:0 0 20px}" +
            ".drop{display:block;border:2px dashed rgba(255,255,255,.16);border-radius:16px;" +
            "padding:34px 18px;text-align:center;color:#9a9aa2;font-size:15px;cursor:pointer}" +
            ".drop b{display:block;color:#f2f2f4;font-size:16px;margin-bottom:6px}" +
            "input[type=file]{display:none}" +
            ".btn{display:block;width:100%;height:54px;line-height:54px;text-align:center;border:0;" +
            "border-radius:14px;background:#63de33;color:#08130a;font-size:17px;font-weight:700;" +
            "margin-top:22px;text-decoration:none}" +
            ".btn.ghost{background:transparent;color:#9a9aa2;" +
            "border:1px solid rgba(255,255,255,.14);font-weight:500;font-size:15px;" +
            "height:48px;line-height:46px}" +
            ".tip{color:#6f6f78;font-size:12px;margin-top:14px;text-align:center}" +
            ".picked{margin-top:14px;font-size:13px;color:#63de33;word-break:break-all}";

    private static String uploadPage() {
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<title>导入音源 · Possi</title><style>" + CSS + "</style></head><body>" +
                "<form class=\"card\" method=\"POST\" action=\"/upload\" " +
                "enctype=\"multipart/form-data\" id=\"f\">" +
                "<div class=\"logo\">Possi</div>" +
                "<h1>导入音乐音源</h1>" +
                "<p class=\"sub\">选洛雪音源的 .js 脚本，可以一次选多个。</p>" +
                "<label class=\"drop\" for=\"file\">" +
                "<b>点这里选文件</b>支持多选，只认 .js</label>" +
                "<input type=\"file\" id=\"file\" name=\"file\" accept=\".js,text/javascript\" multiple " +
                "onchange=\"picked()\">" +
                "<div class=\"picked\" id=\"pk\"></div>" +
                "<button class=\"btn\" type=\"submit\">上传到电视</button>" +
                "<div class=\"tip\">手机和电视要在同一个 Wi-Fi 下</div>" +
                "</form>" +
                "<script>function picked(){var f=document.getElementById('file').files;" +
                "var n=[];for(var i=0;i<f.length;i++)n.push(f[i].name);" +
                "document.getElementById('pk').textContent='已选 '+f.length+' 个：'+n.join('、');}" +
                "</script></body></html>";
    }

    private static String resultPage(String title, String msg) {
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<title>" + title + "</title><style>" + CSS + "</style></head><body>" +
                "<div class=\"card\"><div class=\"logo\">Possi</div>" +
                "<h1>" + title + "</h1><p class=\"sub\">" + msg + "</p>" +
                "<a class=\"btn ghost\" href=\"/\">再传几个</a></div></body></html>";
    }
}
