package com.possi.tvbox;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;

/**
 * Possi · 内置代理 HTTP 服务
 *
 * 蜘蛛返回的原画地址形如 http://127.0.0.1:-1/proxy?do=m3u8&url=…&headers=…，
 * 端口 -1 是 TVBox 生态约定：宿主 App 自己要在本机起一台 /proxy 服务，
 * 把请求转给蜘蛛包里的 com.github.catvod.spider.ProxyOrigin.proxy(Map)。
 *
 * 加固包只在 6677 上跑了它自己的网盘代理（/proxy/play/…，那个不动），
 * /proxy?do=… 这条路由得我们自己补上；否则 EXO 拿到 -1 地址只会
 * IO_UNSPECIFIED / Source error，点了集数就回桌面。
 *
 * 仍然只用 ServerSocket + 手写 HTTP，不引第三方库 —— 电视上越少依赖越稳。
 */
public final class ProxyServer {

    /** 6677 被加固包的网盘代理占着，从这里往后挑一个空闲端口 */
    private static final int[] PORTS = {6678, 6679, 6680, 6681, 6682, 6683};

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

    private static void handle(Socket s) {
        try {
            s.setSoTimeout(15000);
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
            String requestLine = r.readLine();
            if (requestLine == null) return;
            String[] first = requestLine.split(" ");
            if (first.length < 2) return;
            String method = first[0];
            String target = first[1];

            String range = null;
            String line;
            while ((line = r.readLine()) != null && !line.isEmpty()) {
                int idx = line.indexOf(':');
                if (idx <= 0) continue;
                if ("range".equalsIgnoreCase(line.substring(0, idx).trim())) {
                    range = line.substring(idx + 1).trim();
                }
            }

            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                reply(s.getOutputStream(), 405, "text/plain", "method not allowed".getBytes("UTF-8"), true);
                return;
            }
            int q = target.indexOf('?');
            String path = q < 0 ? target : target.substring(0, q);
            if (!path.equals("/proxy") && !path.startsWith("/proxy/")) {
                reply(s.getOutputStream(), 404, "text/plain", "not found".getBytes("UTF-8"), true);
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

            Object[] res = SpiderHost.proxyHandle(params);
            OutputStream out = new BufferedOutputStream(s.getOutputStream(), 8192);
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
            InputStream in = body instanceof InputStream ? (InputStream) body
                    : new ByteArrayInputStream(String.valueOf(body).getBytes("UTF-8"));
            long len = in instanceof ByteArrayInputStream ? ((ByteArrayInputStream) in).available() : -1;

            StringBuilder head = new StringBuilder();
            head.append(code >= 200 && code < 600 ? status(code) : "HTTP/1.1 200 OK").append("\r\n");
            head.append("Content-Type: ").append(mime).append("\r\n");
            if (len >= 0) head.append("Content-Length: ").append(len).append("\r\n");
            head.append("Accept-Ranges: bytes\r\n");
            head.append("Connection: close\r\n\r\n");
            out.write(head.toString().getBytes("UTF-8"));
            if ("GET".equals(method)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            out.flush();
            in.close();
        } catch (Throwable t) {
            if (errCount++ < 20) {
                SpiderHost.note("proxy err: " + t.getClass().getSimpleName() + " " + t.getMessage());
            }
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
