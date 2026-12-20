package com.possi.tvbox;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.TreeSet;

import dalvik.system.DexClassLoader;

/**
 * Possi · 源仓库（spider）执行器
 *
 * 饭太硬 / 影视仓 这类源的站点基本都是 TvBox 的 csp_* 爬虫：
 * 配置里给一个 spider jar（常伪装成 .jpg/.bmp），运行时用 DexClassLoader 加载，
 * 再按 csp_Xxx -> com.github.catvod.spider.Xxx 反射调用：
 *   homeContent(boolean)
 *   categoryContent(String tid, String pg, boolean filter, HashMap extend)
 *   searchContent(String key, boolean quick)
 *   detailContent(List ids)
 *   playerContent(String flag, String id, List vipFlags)
 *
 * 这样 WebView 壳也能跑通真正带封面 / 分类 / 直播的源仓库，而不是一堆点不动的假按钮。
 */
final class SpiderHost {

    private static final String TAG = "PossiSpider";

    private static Context appCtx;
    private static DexClassLoader loader;
    private static String loadedKey = "";
    private static final HashMap<String, Object> INSTANCES = new HashMap<>();
    /** 诊断日志：极米这类机器 logcat 是关的，只能攒起来给 Web 层看 */
    private static final ArrayList<String> NOTES = new ArrayList<>();

    /** 网盘扫码取消/超时后复位蜘蛛状态：词条实例之外，加固包还把“扫码超时”
        记在 Cloud_baidu 等类的静态字段里（实测 i=true / zH=线路名 / Pan.Nl 非空），
        不清掉的话后续 playerContent 会一直秒回“扫码超时请退出重进”，只能杀进程。 */
    static synchronized int resetInstances() {
        int n = INSTANCES.size();
        INSTANCES.clear();
        try {
            Object plo = loader.loadClass("com.github.catvod.spider.Init").getMethod("loader").invoke(null);
            if (plo instanceof ClassLoader) {
                ClassLoader pl = (ClassLoader) plo;
                resetStatic(pl, "com.github.catvod.spider.Cloud_baidu",
                        "i", Boolean.FALSE, "zH", "");
                resetStatic(pl, "com.github.catvod.spider.Cloud_quark",
                        "tF", Boolean.FALSE, "N", "");
                resetStatic(pl, "com.github.catvod.spider.Cloud_uc",
                        "tF", Boolean.FALSE, "N", "");
                resetStatic(pl, "com.github.catvod.spider.Pan",
                        "ee", Boolean.FALSE, "v", Boolean.TRUE,
                        "g9", null, "xa", Long.valueOf(0L), "Nl", null, "OW", null);
            }
        } catch (Throwable t) {
            note("reset scan state err: " + root(t));
        }
        note("reset instances: " + n);
        return n;
    }

    /** 反射复位 payload 类的静态字段（字段不存在/类型不符就跳过，不影响主流程） */
    private static void resetStatic(ClassLoader pl, String cls, Object... kv) {
        try {
            Class<?> c = Class.forName(cls, false, pl);
            for (int i = 0; i + 1 < kv.length; i += 2) {
                try {
                    java.lang.reflect.Field f = c.getDeclaredField(String.valueOf(kv[i]));
                    f.setAccessible(true);
                    Object v = kv[i + 1];
                    if (v == null || f.getType().isInstance(v)) f.set(null, v);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static void note(String s) {
        Log.i(TAG, s);
        if (NOTES.size() > 120) NOTES.remove(0);
        NOTES.add(s);
    }

    static synchronized String notes() {
        StringBuilder sb = new StringBuilder();
        for (String s : NOTES) sb.append(s).append('\n');
        return sb.toString();
    }

    private SpiderHost() {
    }

    static synchronized void attach(Context ctx) {
        if (appCtx == null && ctx != null) {
            appCtx = ctx.getApplicationContext();
        }
    }

    /** 预装 spider jar（配置里的 spider 字段：url 或 url;md5;xxx） */
    static synchronized String install(String spiderField) throws Exception {
        if (appCtx == null) throw new IllegalStateException("spider host 未初始化");
        String raw = spiderField == null ? "" : spiderField.trim();
        if (raw.isEmpty()) throw new IllegalArgumentException("该配置没有 spider 字段");

        String url = raw;
        String md5 = "";
        int cut = raw.indexOf(";md5;");
        if (cut > 0) {
            url = raw.substring(0, cut);
            md5 = raw.substring(cut + 5).trim();
        }
        if (url.isEmpty()) throw new IllegalArgumentException("spider 地址为空");

        String key = url + "#" + md5;
        File dir = new File(appCtx.getFilesDir(), "spider");
        if (!dir.exists()) dir.mkdirs();
        File jar = new File(dir, "spider.jar");
        File stamp = new File(dir, "stamp.txt");

        String stampText = "";
        if (stamp.exists()) {
            try {
                stampText = readSmall(stamp);
            } catch (Exception ignored) {
            }
        }

        if (!jar.exists() || !jar.isFile() || jar.length() < 1024 || !key.equals(stampText)) {
            Log.i(TAG, "download spider " + url);
            byte[] data = Net.getBytes(url, Net.UA_DEFAULT, 60);
            if (data == null || data.length < 1024) throw new IllegalStateException("spider 下载失败（内容为空）");
            // 旧文件可能已被上一轮设成只读（Android 14 动态加载要求），重写前先恢复可写
            if (jar.exists()) jar.setWritable(true, false);
            FileOutputStream fo = new FileOutputStream(jar);
            fo.write(data);
            fo.close();
            // Android 14+（targetSdk 34）禁止 DexClassLoader 加载「可写」的 dex/jar：
            // 报 Writable dex file '/data/user/0/.../spider.jar' is not allowed。
            // 动态代码文件必须标记只读（官方推荐 File.setReadOnly()），否则加固源整个用不了。
            if (!jar.setReadOnly()) {
                try {
                    jar.setWritable(false, false);
                } catch (Throwable ignored) {
                }
            }
            writeSmall(stamp, key);
            loader = null;
            loadedKey = "";
            INSTANCES.clear();
        } else {
            // 历史版本留下的可写 spider.jar：补一次只读，避免升级后仍报 Writable dex file
            if (jar.canWrite()) jar.setReadOnly();
        }

        if (loader == null || !key.equals(loadedKey)) {
            File dexOut = new File(appCtx.getCacheDir(), "spider_dex");
            if (!dexOut.exists()) dexOut.mkdirs();
            loader = new DexClassLoader(jar.getAbsolutePath(), dexOut.getAbsolutePath(), null,
                    appCtx.getClassLoader());
            loadedKey = key;
            initLib();
        }
        return jar.getAbsolutePath();
    }

    /** jar 内部的全局初始化（OkHttp / 请求头 / 日志开关） */
    private static void initLib() {
        // CatVod 系 spider 依赖 com.github.catvod.utils.Path 里的缓存目录，先给它设好
        try {
            Class<?> path = loader.loadClass("com.github.catvod.utils.Path");
            try {
                path.getMethod("set", String.class).invoke(null,
                        appCtx.getFilesDir().getAbsolutePath() + "/");
            } catch (NoSuchMethodException e) {
                path.getMethod("set", java.io.File.class).invoke(null, appCtx.getFilesDir());
            }
            note("Path ok");
        } catch (Throwable t) {
            note("Path init skipped: " + t);
        }
        try {
            Class<?> init = loader.loadClass("com.github.catvod.spider.Init");
            init.getMethod("init", Context.class).invoke(null, appCtx);
            note("Init ok");
        } catch (Throwable t) {
            Throwable cause = t;
            for (int depth = 0; depth < 3; depth++) {
                note("Init failed[" + depth + "]: " + cause);
                if (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
                else break;
            }
            StackTraceElement[] st = cause.getStackTrace();
            for (int i = 0; i < Math.min(8, st.length); i++) {
                note("  at " + st[i]);
            }
        }
        try {
            Class<?> spider = loader.loadClass("com.github.catvod.crawler.Spider");
            spider.getField("debug").setBoolean(null, true);
        } catch (Throwable ignored) {
        }
    }

    /* ---------------- 加固包的内置本地代理 ----------------
     * 蜘蛛给的原画地址是 http://127.0.0.1:-1/proxy?do=m3u8&url=…，
     * 端口 -1 是 TVBox 生态里的「占位端口」：宿主 App 要把它换成自己
     * 代理服务器的真实端口（加固包加载起来后就在 6677 上监听）。
     * 注意：绝不能重复调 Proxy.proxy(Map) —— 它会把旧服务关掉再起一个新的
     * （实测 6677 会让位到 6678），正在播的片子会直接断流。
     * 这里只做「识别端口 + 替换」，不碰它的服务。 */
    private static int proxyPort;
    private static String proxyNote = "";

    static synchronized int proxyPort() {
        return ensureProxyPort();
    }

    static synchronized String proxyNote() {
        return proxyNote;
    }

    /** 把地址里的 127.0.0.1:-1 换成本机 /proxy 服务的真实端口；起不来就原样返回 */
    static String fixProxyUrl(String url) {
        if (url == null || url.isEmpty()) return "";
        if (url.indexOf(":-1/") < 0 && !url.contains(":-1?")) return url;
        int port = ProxyServer.start();
        if (port <= 0) return url;
        return url.replace("127.0.0.1:-1", "127.0.0.1:" + port)
                .replace("localhost:-1", "127.0.0.1:" + port)
                .replace("0.0.0.0:-1", "127.0.0.1:" + port);
    }

    /** 代理请求转发：payload 里的 ProxyOrigin.proxy(Map) 才是真正的实现 */
    private static Method proxyMethod;

    static Object[] proxyHandle(HashMap<String, String> params) throws Throwable {
        if (loader == null) throw new IllegalStateException("spider 未安装");
        if (proxyMethod == null) {
            Object pl = loader.loadClass("com.github.catvod.spider.Init").getMethod("loader").invoke(null);
            Class<?> c;
            try {
                /* FongMi 的 JarLoader 调的是 com.github.catvod.spider.Proxy.proxy(Map)（含 netdisk / danmu 等 do=xxx）；
                   它和 Init 一样在 spider.jar 壳里，必须用加载 spider.jar 的 DexClassLoader 找 */
                c = Class.forName("com.github.catvod.spider.Proxy", true, (ClassLoader) loader);
            } catch (Throwable e) {
                try {
                    c = Class.forName("com.github.catvod.spider.Proxy", true, (ClassLoader) pl);
                } catch (Throwable e2) {
                    c = Class.forName("com.github.catvod.spider.ProxyOrigin", true, (ClassLoader) pl);
                }
            }
            cachedProxyClassName = c.getName();
            proxyMethod = c.getDeclaredMethod("proxy", java.util.Map.class);
            proxyMethod.setAccessible(true);
        }
        /* 代理线程是自建线程，上下文类加载器默认是宿主；加固壳里的 Proxy 分发可能靠 TCCL 找类 */
        ClassLoader prevCl = Thread.currentThread().getContextClassLoader();
        Object[] pr;
        try {
            Thread.currentThread().setContextClassLoader((ClassLoader) loader);
            pr = (Object[]) proxyMethod.invoke(null, params);
        } finally {
            Thread.currentThread().setContextClassLoader(prevCl);
        }
        if ("danmu".equals(params.get("do"))) {
            StringBuilder sb = new StringBuilder();
            if (pr != null) for (Object o : pr) sb.append(o == null ? "null" : (o instanceof byte[] ? ("bytes[" + ((byte[]) o).length + "]") : (o instanceof java.io.InputStream ? streamDiag((java.io.InputStream) o) : String.valueOf(o).substring(0, Math.min(60, String.valueOf(o).length()))))).append(" | ");
            android.util.Log.i("PossiDanmaku", "proxyHandle class=" + (cachedProxyClassName) + " res=" + sb + " params=" + params.keySet());
        }
        return pr;
    }
    private static String streamDiag(java.io.InputStream in) {
        StringBuilder d = new StringBuilder("stream:").append(in.getClass().getName());
        if (in instanceof java.io.ByteArrayInputStream) d.append("[").append(((java.io.ByteArrayInputStream) in).available()).append("]");
        try {
            java.lang.reflect.Field f = in.getClass().getDeclaredField("ch");
            f.setAccessible(true);
            Object ch = f.get(in);
            d.append(" ch=").append(ch == null ? "null" : ch.getClass().getName());
            if (ch instanceof java.nio.channels.SocketChannel) {
                d.append(" remote=").append(((java.nio.channels.SocketChannel) ch).getRemoteAddress());
            } else if (ch instanceof java.nio.channels.FileChannel) {
                d.append(" size=").append(((java.nio.channels.FileChannel) ch).size()).append(" pos=").append(((java.nio.channels.FileChannel) ch).position());
                try {
                    java.lang.reflect.Field pf = ch.getClass().getDeclaredField("fd");
                    pf.setAccessible(true);
                } catch (Throwable ignored) { }
            }
        } catch (Throwable t) {
            d.append(" chErr=").append(t);
        }
        return d.toString();
    }

    private static String cachedProxyClassName = "";

    /** 找出本进程自己监听的代理端口（加固包一般在 6677；万一被占会顺延） */
    static synchronized int ensureProxyPort() {
        TreeSet<Integer> mine = ownListenPorts();
        if (proxyPort > 0 && mine.contains(proxyPort)) return proxyPort;
        int port = 0;
        if (mine.contains(6677)) port = 6677;
        else for (Integer p : mine) {
            if (p >= 6600 && p <= 6800) {
                port = p;
                break;
            }
        }
        proxyNote = "own=" + mine;
        if (port != proxyPort) note("proxy port -> " + port + " (" + proxyNote + ")");
        proxyPort = port;
        return port;
    }

    /**
     * 本进程处于 LISTEN(0A) 的端口。
     * /proc/net/tcp 是全机视图（能看到别的 App 的 6677），
     * 所以先扫 /proc/self/fd 里自己的 socket inode，再和 tcp 表对 inode，
     * 这样才不会把别人的 6677 当成自己的代理。
     */
    private static TreeSet<Integer> ownListenPorts() {
        TreeSet<Integer> result = new TreeSet<>();
        java.util.HashSet<String> inodes = new java.util.HashSet<>();
        File[] fds = new File("/proc/self/fd").listFiles();
        if (fds != null) {
            for (File fd : fds) {
                try {
                    String link = java.nio.file.Files.readSymbolicLink(fd.toPath()).toString();
                    if (link.startsWith("socket:[")) {
                        inodes.add(link.substring(8, link.length() - 1));
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        String[] files = {"/proc/net/tcp", "/proc/net/tcp6"};
        for (String f : files) {
            BufferedReader br = null;
            try {
                br = new BufferedReader(new InputStreamReader(new FileInputStream(f)));
                String line;
                int row = 0;
                while ((line = br.readLine()) != null) {
                    if (++row == 1) continue;
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length < 10 || !"0A".equalsIgnoreCase(parts[3])) continue;
                    if (!inodes.contains(parts[9])) continue;
                    String local = parts[1];
                    int colon = local.lastIndexOf(':');
                    if (colon < 0) continue;
                    try {
                        result.add(Integer.parseInt(local.substring(colon + 1), 16));
                    } catch (NumberFormatException ignored) {
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (br != null) try {
                    br.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return result;
    }

    /** 诊断：把 payload 里类名含关键词的类列出来（找 Proxy / 本地服务实现用） */
    static String payloadClasses(String keyword) {
        StringBuilder sb = new StringBuilder();
        try {
            Object pl = loader.loadClass("com.github.catvod.spider.Init").getMethod("loader").invoke(null);
            if (!(pl instanceof ClassLoader)) return "loader=" + pl;
            Class<?> bdl = Class.forName("dalvik.system.BaseDexClassLoader");
            java.lang.reflect.Field plF = bdl.getDeclaredField("pathList");
            plF.setAccessible(true);
            Object pathList = plF.get(pl);
            java.lang.reflect.Field deF = pathList.getClass().getDeclaredField("dexElements");
            deF.setAccessible(true);
            Object[] elements = (Object[]) deF.get(pathList);
            java.lang.reflect.Method entries = Class.forName("dalvik.system.DexFile").getMethod("entries");
            String kw = keyword == null ? "" : keyword.toLowerCase();
            int hit = 0;
            for (Object e : elements) {
                java.lang.reflect.Field dfF = e.getClass().getDeclaredField("dexFile");
                dfF.setAccessible(true);
                Object df = dfF.get(e);
                if (df == null) continue;
                java.util.Enumeration<?> en = (java.util.Enumeration<?>) entries.invoke(df);
                while (en.hasMoreElements()) {
                    String n = String.valueOf(en.nextElement());
                    if (kw.isEmpty() || n.toLowerCase().contains(kw)) {
                        if (hit++ < 120) sb.append(n).append('\n');
                    }
                }
            }
            sb.append("total=").append(hit);
        } catch (Throwable t) {
            sb.append("err ").append(root(t));
        }
        return sb.toString();
    }

    /** 诊断：列一个类的方法/字段（静态字段顺带打印当前值） */
    static String payloadClass(String name) {
        StringBuilder sb = new StringBuilder();
        try {
            Object pl = loader.loadClass("com.github.catvod.spider.Init").getMethod("loader").invoke(null);
            Class<?> c = Class.forName(name, false, (ClassLoader) pl);
            sb.append("class ").append(c.getName()).append('\n');
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                boolean st = java.lang.reflect.Modifier.isStatic(m.getModifiers());
                sb.append(st ? "SM " : "M ").append(m.getReturnType().getSimpleName()).append(' ')
                        .append(m.getName()).append('(');
                Class<?>[] ps = m.getParameterTypes();
                for (int i = 0; i < ps.length; i++) sb.append(i > 0 ? "," : "").append(ps[i].getSimpleName());
                sb.append(")\n");
            }
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                boolean st = java.lang.reflect.Modifier.isStatic(f.getModifiers());
                sb.append(st ? "S " : "F ").append(f.getType().getSimpleName()).append(' ')
                        .append(f.getName());
                if (st) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(null);
                        String s = String.valueOf(v);
                        sb.append(" = ").append(s.length() > 80 ? s.substring(0, 80) + "…" : s);
                    } catch (Throwable ignored) {
                    }
                }
                sb.append('\n');
            }
        } catch (Throwable t) {
            sb.append("err ").append(root(t));
        }
        return sb.toString();
    }

    /** 诊断：反射调一个 payload 类的无参静态方法 */
    static String payloadInvoke(String name, String method) {
        try {
            Object pl = loader.loadClass("com.github.catvod.spider.Init").getMethod("loader").invoke(null);
            Class<?> c = Class.forName(name, true, (ClassLoader) pl);
            java.lang.reflect.Method m = c.getDeclaredMethod(method);
            m.setAccessible(true);
            Object r;
            if (java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                r = m.invoke(null);
            } else {
                java.lang.reflect.Constructor<?> k = c.getDeclaredConstructor();
                k.setAccessible(true);
                r = m.invoke(k.newInstance());
            }
            String s = String.valueOf(r);
            return s.length() > 200 ? s.substring(0, 200) + "…" : s;
        } catch (Throwable t) {
            return "err " + root(t);
        }
    }

    /** 诊断：直接反射调 payload 的 ProxyOrigin.proxy(Map)，绕开 HTTP 看真实异常 */
    static String callProxy(String doVal, String url, String headers) {
        try {
            Object pl = loader.loadClass("com.github.catvod.spider.Init").getMethod("loader").invoke(null);
            Class<?> c = Class.forName("com.github.catvod.spider.ProxyOrigin", true, (ClassLoader) pl);
            HashMap<String, String> p = new HashMap<>();
            if (doVal != null) p.put("do", doVal);
            if (url != null) p.put("url", url);
            if (headers != null && !headers.isEmpty()) p.put("headers", headers);
            Object r = c.getDeclaredMethod("proxy", java.util.Map.class).invoke(null, p);
            if (r == null) return "null";
            if (r instanceof Object[]) {
                Object[] a = (Object[]) r;
                StringBuilder sb = new StringBuilder("Object[" + a.length + "]");
                for (int i = 0; i < a.length; i++) {
                    Object o = a[i];
                    String s = o == null ? "null" : String.valueOf(o);
                    if (s.length() > 80) s = s.substring(0, 80) + "…";
                    sb.append(' ').append(i).append('=').append(o == null ? "null"
                            : o.getClass().getSimpleName() + ":" + s);
                }
                return sb.toString();
            }
            String s = String.valueOf(r);
            return s.length() > 200 ? s.substring(0, 200) + "…" : s;
        } catch (Throwable t) {
            t.printStackTrace();
            Throwable c = t;
            while (c.getCause() != null && c.getCause() != c) c = c.getCause();
            StringBuilder sb = new StringBuilder("err " + c);
            StackTraceElement[] st = c.getStackTrace();
            for (int i = 0; i < Math.min(4, st.length); i++) sb.append("\n  at ").append(st[i]);
            return sb.toString();
        }
    }

    private static String root(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        return c.getClass().getSimpleName() + ": " + c.getMessage();
    }

    /** 诊断：起一次自建 /proxy 服务，再拿真实地址打一发，看能不能拿到 m3u8 */
    static String probe(String sampleUrl) {
        StringBuilder sb = new StringBuilder();
        sb.append("loader=").append(loader == null ? "null" : "ok").append('\n');
        sb.append("own=").append(ownListenPorts()).append('\n');
        int appPort = ProxyServer.start();
        sb.append("appProxy=").append(appPort).append('\n');
        sb.append("note=").append(proxyNote).append('\n');
        if (appPort > 0 && sampleUrl != null && !sampleUrl.isEmpty()) {
            String fixed = fixProxyUrl(sampleUrl);
            String path = fixed.substring(fixed.indexOf('/', 8));
            sb.append("app[").append(appPort).append("] ").append(httpBody(appPort, path)).append('\n');
        }
        return sb.toString();
    }

    /** 抓一次响应体（HTTP 500 也会读 errorStream；gzip 先解开），看清代理到底吐了什么 */
    private static String httpBody(int port, String path) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:" + port + path).openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(8000);
            java.io.InputStream in = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in == null) return "(no body)";
            if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new java.util.zip.GZIPInputStream(in);
            byte[] b = new byte[512];
            int n = in.read(b);
            in.close();
            if (n <= 0) return "(empty body)";
            return new String(b, 0, n, "UTF-8").replace("\n", " / ");
        } catch (Throwable t) {
            return "err " + root(t);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /* ---------------- 取 spider 实例 ----------------
     * 现在流行的源（饭太硬等）给的都是「加固包」：spider.jar 里只有一个几十 KB 的壳
     * （classes.dex 里只有一堆 XxxGuard 空壳 + Init/DexNative），
     * 真正的类在 assets/*.guard 里，运行时由 Init.init() 解出来挂到它自己的加载链上。
     *
     * 这种包直接 Class.forName("...DouDouGuard") 一定会炸：
     * 壳类的父类 com.github.catvod.crawler.Spider 还不在 classpath 上，
     * 报出来的就是一个光秃秃的 NoClassDefFoundError: com.github.catvod.spider.DouDouGuard。
     *
     * 正确姿势是 Init.getSpider(api)：它内部会先解密、再按 api 名实例化。
     * 老式（非加固）jar 里没有这个方法，就走下面的逐级 Class.forName 兜底。 */
    private static Object spider(String api, String ext) throws Exception {
        if (loader == null) throw new IllegalStateException("spider 未安装");
        String apiKey = api == null ? "" : api.trim();
        if (apiKey.isEmpty()) throw new IllegalArgumentException("站点 api 为空");
        Object cached = INSTANCES.get(apiKey);
        if (cached != null) return cached;

        Object obj = viaInit(apiKey);
        if (obj == null) obj = viaLoaders(apiKey);
        if (obj == null) throw new ClassNotFoundException(apiKey);

        String extText = ext == null ? "" : URLDecoder.decode(ext, "UTF-8");
        try {
            invoke(obj, "init", new Object[]{appCtx, extText});
        } catch (NoSuchMethodException e) {
            try {
                invoke(obj, "init", new Object[]{appCtx});
            } catch (NoSuchMethodException ignored) {
            }
        }
        INSTANCES.put(apiKey, obj);
        return obj;
    }

    /** 加固包的正路：com.github.catvod.spider.Init.getSpider(String) */
    private static Object viaInit(String apiKey) {
        Class<?> init;
        try {
            init = loader.loadClass("com.github.catvod.spider.Init");
        } catch (Throwable t) {
            return null;
        }
        Method get;
        try {
            get = init.getMethod("getSpider", String.class);
        } catch (Throwable t) {
            return null;
        }
        String[] tries = {apiKey, bareName(apiKey)};
        for (String name : tries) {
            try {
                Object sp = get.invoke(null, name);
                if (sp != null) {
                    note("getSpider ok: " + name + " -> " + sp.getClass().getName());
                    return sp;
                }
            } catch (Throwable t) {
                Throwable c = t;
                while (c.getCause() != null && c.getCause() != c) c = c.getCause();
                note("getSpider(" + name + ") failed: " + c);
            }
        }
        return null;
    }

    /** 老式 jar：把几个可能的加载器依次试一遍 */
    private static Object viaLoaders(String apiKey) {
        String fqcn = fqcnOf(apiKey);
        ArrayList<ClassLoader> chain = new ArrayList<>();
        chain.add(loader);
        /* Init 自己可能另建了一个 DexClassLoader（解出来的 payload 挂在它下面） */
        try {
            Class<?> init = loader.loadClass("com.github.catvod.spider.Init");
            Object l1 = init.getMethod("loader").invoke(null);
            if (l1 instanceof ClassLoader) chain.add((ClassLoader) l1);
            Object l2 = init.getMethod("classLoader").invoke(null);
            if (l2 instanceof ClassLoader) chain.add((ClassLoader) l2);
        } catch (Throwable ignored) {
        }
        if (appCtx != null) chain.add(appCtx.getClassLoader());
        for (ClassLoader cl : chain) {
            try {
                Class<?> cls = Class.forName(fqcn, true, cl);
                Object obj = cls.getDeclaredConstructor().newInstance();
                note("forName ok: " + fqcn + " via " + cl.getClass().getName());
                return obj;
            } catch (Throwable t) {
                Throwable c = t;
                while (c.getCause() != null && c.getCause() != c) c = c.getCause();
                note("forName miss: " + fqcn + " @ " + cl.getClass().getSimpleName() + " -> " + c);
            }
        }
        return null;
    }

    private static String bareName(String apiKey) {
        if (apiKey.startsWith("csp_")) return apiKey.substring(4);
        return apiKey;
    }

    private static String fqcnOf(String apiKey) {
        if (apiKey.startsWith("csp_")) return "com.github.catvod.spider." + apiKey.substring(4);
        if (apiKey.indexOf('.') > 0) return apiKey;
        return "com.github.catvod.spider." + apiKey;
    }

    private static Object invoke(Object target, String name, Object[] args) throws Exception {
        Method best = null;
        for (Method m : target.getClass().getMethods()) {
            if (!m.getName().equals(name)) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length != args.length) continue;
            boolean ok = true;
            for (int i = 0; i < p.length; i++) {
                if (args[i] == null) {
                    if (p[i].isPrimitive()) { ok = false; break; }
                } else if (!boxed(p[i]).isAssignableFrom(args[i].getClass())) {
                    ok = false;
                    break;
                }
            }
            if (ok) { best = m; break; }
        }
        if (best == null) {
            throw new NoSuchMethodException(name + "/" + args.length + " on " + target.getClass().getName());
        }
        try {
            return best.invoke(target, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw new RuntimeException(cause);
        }
    }

    private static Class<?> boxed(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == boolean.class) return Boolean.class;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == float.class) return Float.class;
        if (c == short.class) return Short.class;
        if (c == byte.class) return Byte.class;
        if (c == char.class) return Character.class;
        return c;
    }

    /* ---------------- 对外：给 Web 层调用的 5 个动作 ---------------- */

    static String call(Context ctx, String spiderField, String api, String ext,
                       String op, String a, String b, String c) throws Exception {
        attach(ctx);
        install(spiderField);
        note("call op=" + op + " api=" + api);
        Object sp = spider(api, ext);
        String action = op == null ? "" : op;

        if ("home".equals(action)) {
            Object r = invoke(sp, "homeContent", new Object[]{!"0".equals(a)});
            String out = str(r);
            Log.i(TAG, "home " + api + " -> " + out.length() + " chars");
            if (out.length() < 400) Log.i(TAG, "home body: " + out);
            return out;
        }
        if ("category".equals(action)) {
            HashMap<String, String> extend = new HashMap<>();
            if (c != null && !c.isEmpty()) {
                String[] pairs = c.split("&");
                for (String p : pairs) {
                    int eq = p.indexOf('=');
                    if (eq > 0) extend.put(p.substring(0, eq), URLDecoder.decode(p.substring(eq + 1), "UTF-8"));
                }
            }
            Object r = invoke(sp, "categoryContent",
                    new Object[]{a == null ? "" : a, b == null || b.isEmpty() ? "1" : b, true, extend});
            return str(r);
        }
        if ("search".equals(action)) {
            Object r;
            try {
                r = invoke(sp, "searchContent", new Object[]{a == null ? "" : a, !"0".equals(b)});
            } catch (NoSuchMethodException e) {
                r = invoke(sp, "searchContent",
                        new Object[]{a == null ? "" : a, !"0".equals(b), c == null ? "1" : c});
            }
            return str(r);
        }
        if ("detail".equals(action)) {
            List<String> ids = new ArrayList<>();
            if (a != null && !a.isEmpty()) {
                for (String id : a.split(",")) {
                    if (!id.trim().isEmpty()) ids.add(URLDecoder.decode(id.trim(), "UTF-8"));
                }
            }
            Object r = invoke(sp, "detailContent", new Object[]{ids});
            return str(r);
        }
        if ("player".equals(action)) {
            List<String> flags = new ArrayList<>();
            if (c != null && !c.isEmpty()) {
                for (String f : c.split(",")) flags.add(f);
            }
            Object r = invoke(sp, "playerContent",
                    new Object[]{a == null || a.isEmpty() ? "" : a, b == null ? "" : b, flags});
            return str(r);
        }
        throw new IllegalArgumentException("未知动作 " + action);
    }

    private static String str(Object r) {
        return r == null ? "" : String.valueOf(r);
    }

    private static String readSmall(File f) throws Exception {
        byte[] b = new byte[(int) Math.min(f.length(), 4096)];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        int n = in.read(b);
        in.close();
        return n <= 0 ? "" : new String(b, 0, n, "UTF-8");
    }

    private static void writeSmall(File f, String text) throws Exception {
        FileOutputStream fo = new FileOutputStream(f);
        fo.write(text.getBytes("UTF-8"));
        fo.close();
    }
}
