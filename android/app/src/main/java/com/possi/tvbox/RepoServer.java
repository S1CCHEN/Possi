package com.possi.tvbox;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;

/**
 * Possi · 扫码推送源仓库（局域网接收页）
 *
 * 电视上打字太痛苦，所以在手机上填：这里起一个极小的 HTTP 服务，
 * 电视把地址画成二维码，手机微信扫开就是一个只有两个输入框的网页，
 * 提交后通过 evaluateJavascript 把「名称 + 地址」回传给页面。
 *
 * 只用 ServerSocket + 手写 HTTP，不引入任何框架 —— 依赖越少，电视上越稳。
 */
public final class RepoServer {

    private static final int[] PORTS = {8899, 8898, 8897, 8896, 8890};
    private static ServerSocket server;
    private static Thread thread;
    private static volatile boolean running;

    private RepoServer() {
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
                    postJs(main, webView, "window.__possiRepoServerError&&window.__possiRepoServerError(" +
                            jsQuote("电视上的接收端口都被占用了（8890-8899），重启一下应用再试") + ");");
                    return;
                }
                server = ss;
                running = true;
                String ip = lanIp(app);
                if (ip == null) {
                    postJs(main, webView, "window.__possiRepoServerError&&window.__possiRepoServerError(" +
                            jsQuote("电视没有连上局域网，先把电视和手机连到同一个 Wi-Fi") + ");");
                    stop();
                    return;
                }
                final String url = "http://" + ip + ":" + port + "/";
                postJs(main, webView, "window.__possiRepoServer&&window.__possiRepoServer(" +
                        jsQuote(url) + ");");
                acceptLoop(ss, webView, main);
            }
        }, "possi-repo-server").start();
    }

    public static synchronized void stop() {
        running = false;
        if (server != null) {
            try { server.close(); } catch (Throwable ignored) { }
            server = null;
        }
        thread = null;
    }

    private static void acceptLoop(ServerSocket ss, final WebView webView, final Handler main) {
        while (running && !ss.isClosed()) {
            Socket s = null;
            try {
                s = ss.accept();
                handle(s, webView, main);
            } catch (Throwable e) {
                /* 关闭时会抛 SocketException，正常退出 */
            } finally {
                try { if (s != null) s.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static void handle(Socket s, WebView webView, Handler main) throws IOException {
        s.setSoTimeout(12000);
        InputStream in = s.getInputStream();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        String requestLine = r.readLine();
        if (requestLine == null) return;
        String[] parts = requestLine.split(" ");
        if (parts.length < 2) return;
        String method = parts[0];
        String path = parts[1];
        int contentLength = 0;
        String line;
        while ((line = r.readLine()) != null && !line.isEmpty()) {
            int idx = line.indexOf(':');
            if (idx > 0) {
                String k = line.substring(0, idx).trim();
                String v = line.substring(idx + 1).trim();
                if ("content-length".equalsIgnoreCase(k)) {
                    try { contentLength = Integer.parseInt(v); } catch (Exception ignored) { }
                }
            }
        }

        OutputStream out = s.getOutputStream();
        if ("GET".equals(method) && (path.equals("/") || path.startsWith("/?"))) {
            respond(out, 200, "text/html; charset=utf-8", FORM_HTML);
            return;
        }
        if ("POST".equals(method) && path.startsWith("/save")) {
            StringBuilder body = new StringBuilder();
            for (int i = 0; i < contentLength; i++) {
                int c = r.read();
                if (c < 0) break;
                body.append((char) c);
            }
            Map<String, String> form = parseForm(body.toString());
            String name = trim(form.get("name"));
            String url = trim(form.get("url"));
            if (url.isEmpty()) {
                respond(out, 200, "text/html; charset=utf-8", page("没填地址", "源仓库地址不能为空，返回上一页重填。"));
                return;
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                respond(out, 200, "text/html; charset=utf-8",
                        page("地址格式不对", "源仓库地址要以 http:// 或 https:// 开头。"));
                return;
            }
            final String js = "window.__possiRepoPush&&window.__possiRepoPush(" +
                    jsQuote(name) + "," + jsQuote(url) + ");";
            postJs(main, webView, js);
            respond(out, 200, "text/html; charset=utf-8",
                    page("已推送到 Possi", "电视上应该已经弹出提示了，可以直接关掉这个页面。"));
            return;
        }
        respond(out, 404, "text/plain; charset=utf-8", "not found");
    }

    private static void respond(OutputStream out, int code, String type, String body) throws IOException {
        byte[] data = body.getBytes("UTF-8");
        String head = "HTTP/1.1 " + code + " " + (code == 200 ? "OK" : "Not Found") + "\r\n" +
                "Content-Type: " + type + "\r\n" +
                "Content-Length: " + data.length + "\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        out.write(data);
        out.flush();
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> map = new HashMap<>();
        if (body == null) return map;
        String[] pairs = body.split("&");
        for (String p : pairs) {
            int idx = p.indexOf('=');
            String k = idx >= 0 ? p.substring(0, idx) : p;
            String v = idx >= 0 ? p.substring(idx + 1) : "";
            try {
                map.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
            } catch (Exception ignored) {
            }
        }
        return map;
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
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

    /** 取本机局域网 IPv4（优先 wlan0） */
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
                String nm = nif.getName() == null ? "" : nif.getName().toLowerCase();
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

    private static String page(String title, String msg) {
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<title>" + title + "</title><style>" + CSS + "</style></head><body>" +
                "<div class=\"card\"><div class=\"logo\">Possi</div>" +
                "<h1>" + title + "</h1><p class=\"sub\">" + msg + "</p>" +
                "<a class=\"btn ghost\" href=\"/\">返回</a></div></body></html>";
    }

    private static final String CSS =
            "*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}" +
            "body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;" +
            "background:#0b0b0d;color:#f2f2f4;font:16px/1.6 -apple-system,BlinkMacSystemFont,'PingFang SC'," +
            "'Microsoft YaHei',sans-serif;padding:24px}" +
            ".card{width:100%;max-width:460px;background:#141417;border:1px solid rgba(255,255,255,.08);" +
            "border-radius:20px;padding:28px 24px 24px}" +
            ".logo{display:inline-block;font-size:13px;font-weight:700;letter-spacing:.14em;color:#0b0b0d;" +
            "background:#63de33;border-radius:8px;padding:3px 9px;margin-bottom:18px}" +
            "h1{font-size:22px;margin:0 0 6px}" +
            ".sub{color:#9a9aa2;font-size:14px;margin:0 0 20px}" +
            "label{display:block;font-size:13px;color:#9a9aa2;margin:16px 0 7px}" +
            "input{width:100%;height:52px;border-radius:12px;border:1px solid rgba(255,255,255,.12);" +
            "background:#0e0e11;color:#f2f2f4;font-size:16px;padding:0 14px;outline:none}" +
            "input:focus{border-color:#63de33}" +
            ".btn{display:block;width:100%;height:54px;line-height:54px;text-align:center;border:0;" +
            "border-radius:14px;background:#63de33;color:#08130a;font-size:17px;font-weight:700;" +
            "margin-top:26px;text-decoration:none}" +
            ".btn.ghost{background:transparent;color:#9a9aa2;border:1px solid rgba(255,255,255,.14);" +
            "font-weight:500;font-size:15px;height:48px;line-height:46px}" +
            ".tip{color:#6f6f78;font-size:12px;margin-top:14px;text-align:center}";

    private static final String FORM_HTML =
            "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<title>推送源仓库 · Possi</title><style>" + CSS + "</style></head><body>" +
            "<form class=\"card\" method=\"POST\" action=\"/save\">" +
            "<div class=\"logo\">Possi</div>" +
            "<h1>推送源仓库</h1>" +
            "<p class=\"sub\">填好后点下面按钮，电视会自动添加并载入这个源仓库。</p>" +
            "<label>源仓库名称（可留空，默认用域名）</label>" +
            "<input name=\"name\" placeholder=\"例如：饭太硬 / 小苹果\" autocomplete=\"off\">" +
            "<label>源仓库地址</label>" +
            "<input name=\"url\" placeholder=\"https://example.com/tvbox.json\" " +
            "inputmode=\"url\" autocapitalize=\"off\" autocorrect=\"off\" required>" +
            "<button class=\"btn\" type=\"submit\">推送到 Possi</button>" +
            "<div class=\"tip\">手机和电视要连同一个 Wi-Fi</div>" +
            "</form></body></html>";
}
