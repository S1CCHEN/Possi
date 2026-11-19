package com.possi.tvbox;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Possi · 洛雪音源脚本仓库
 *
 * 为什么不用 localStorage：一个音源脚本动辄 300KB～1.4MB，WebView 的
 * localStorage 总共才 5MB 左右，存两三个就写不进去了。所以脚本一律落到
 * 应用私有目录，页面只通过桥按需读取。
 *
 * 目录结构：
 *   files/lxsrc/<id>.js      脚本原文
 *   files/lxsrc/meta.json    { "<id>": { name, enabled, pending } }
 *
 * pending 是「卡死探测」标记：加载前写 true，加载成功后清掉。
 * 下次启动如果看到某个源还是 true，说明它上次执行时把主线程锁死了
 * （音源里确实有混淆到死循环的），这时自动禁用它，避免每次启动都卡。
 */
final class LxStore {

    private static final String DIR = "lxsrc";
    private static final String META = "meta.json";
    /** 单脚本上限 8MB，超过基本可以确定不是正常音源 */
    private static final long MAX_SIZE = 8L * 1024 * 1024;

    private LxStore() {
    }

    private static File dir(Context ctx) {
        File d = new File(ctx.getFilesDir(), DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static File metaFile(Context ctx) {
        return new File(dir(ctx), META);
    }

    /* ---------------- meta ---------------- */

    private static JSONObject readMeta(Context ctx) {
        File f = metaFile(ctx);
        if (!f.exists()) return new JSONObject();
        try {
            String s = new String(readAll(new FileInputStream(f)), Charset.forName("UTF-8"));
            return new JSONObject(s);
        } catch (Throwable e) {
            return new JSONObject();
        }
    }

    private static void writeMeta(Context ctx, JSONObject meta) {
        try {
            FileOutputStream out = new FileOutputStream(metaFile(ctx));
            out.write(meta.toString().getBytes(Charset.forName("UTF-8")));
            out.flush();
            out.close();
        } catch (Throwable ignored) {
        }
    }

    private static JSONObject metaOf(JSONObject meta, String id) {
        JSONObject m = meta.optJSONObject(id);
        if (m == null) {
            m = new JSONObject();
            try { meta.put(id, m); } catch (Throwable ignored) { }
        }
        return m;
    }

    /* ---------------- 文件 ---------------- */

    /**
     * id 会直接当文件名用，所以必须挡掉路径分隔符和控制字符。
     * 但中文要留着 —— 音源文件名几乎都是中文，全过滤掉会变成「112」「src1793…」
     * 这种没法辨认的 id，设置页里看着一头雾水。
     */
    static String safeId(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length() && sb.length() < 48; i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c == 0x7f) continue;
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?'
                    || c == '"' || c == '<' || c == '>' || c == '|') continue;
            if (c == '.') continue;   // 点会被当成扩展名分隔，一律去掉
            sb.append(c);
        }
        /* 去掉首尾空格，Windows/adb 传过来的文件名常带 */
        String s = sb.toString().trim();
        return s.length() == 0 ? ("src" + System.currentTimeMillis()) : s;
    }

    /** 由文件名生成一个不重复的 id */
    static String newId(Context ctx, String fileName) {
        String base = safeId(fileName == null ? "src" : fileName.replaceAll("\\.[^.]+$", ""));
        if (base.isEmpty()) base = "src";
        File f = new File(dir(ctx), base + ".js");
        if (!f.exists()) return base;
        for (int i = 2; i < 999; i++) {
            String id = base + "-" + i;
            if (!new File(dir(ctx), id + ".js").exists()) return id;
        }
        return base + "-" + System.currentTimeMillis();
    }

    /**
     * 从脚本开头的注释块里抠 @name。
     * 用它当 id 比用文件名好认：文件名可能是「xxx-latest.js」这种。
     */
    static String metaName(String code) {
        if (code == null || code.isEmpty()) return "";
        String head = code.length() > 4000 ? code.substring(0, 4000) : code;
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("@name\\s+([^\\r\\n*]+)", java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(head);
            if (m.find()) return m.group(1).trim();
        } catch (Throwable ignored) {
        }
        return "";
    }

    static String read(Context ctx, String id) {
        File f = new File(dir(ctx), safeId(id) + ".js");
        if (!f.exists()) return "";
        try {
            return new String(readAll(new FileInputStream(f)), Charset.forName("UTF-8"));
        } catch (Throwable e) {
            return "";
        }
    }

    static boolean save(Context ctx, String id, String code) {
        if (code == null || code.length() == 0) return false;
        if (code.length() > MAX_SIZE) return false;
        try {
            File f = new File(dir(ctx), safeId(id) + ".js");
            FileOutputStream out = new FileOutputStream(f);
            out.write(code.getBytes(Charset.forName("UTF-8")));
            out.flush();
            out.close();
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    static boolean delete(Context ctx, String id) {
        String sid = safeId(id);
        File f = new File(dir(ctx), sid + ".js");
        boolean ok = !f.exists() || f.delete();
        JSONObject meta = readMeta(ctx);
        meta.remove(sid);
        writeMeta(ctx, meta);
        return ok;
    }

    /* ---------------- 对外：列表 / 状态 ---------------- */

    /**
     * 列出全部脚本元信息（不含内容，内容按需 lxRead 取）。
     * 返回 JSON 数组字符串：[{id,name,size,enabled,pending}]
     */
    static String list(Context ctx) {
        JSONObject meta = readMeta(ctx);
        File d = dir(ctx);
        File[] files = d.listFiles();
        List<String> items = new ArrayList<>();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (!n.endsWith(".js")) continue;
                String id = n.substring(0, n.length() - 3);
                JSONObject m = meta.optJSONObject(id);
                JSONObject o = new JSONObject();
                try {
                    o.put("id", id);
                    o.put("name", m != null ? m.optString("name", id) : id);
                    o.put("size", f.length());
                    o.put("enabled", m == null || m.optBoolean("enabled", true));
                    o.put("pending", m != null && m.optBoolean("pending", false));
                } catch (Throwable ignored) {
                }
                items.add(o.toString());
            }
        }
        return "[" + join(items) + "]";
    }

    /** 上次启动时卡死、这次应该跳过的 id 列表（JSON 数组） */
    static String pendingIds(Context ctx) {
        JSONObject meta = readMeta(ctx);
        List<String> out = new ArrayList<>();
        Iterator<String> it = meta.keys();
        while (it.hasNext()) {
            String id = it.next();
            JSONObject m = meta.optJSONObject(id);
            if (m != null && m.optBoolean("pending", false)) {
                out.add(JSONObject.quote(id));
            }
        }
        return "[" + join(out) + "]";
    }

    static void setEnabled(Context ctx, String id, boolean on) {
        JSONObject meta = readMeta(ctx);
        JSONObject m = metaOf(meta, safeId(id));
        try {
            m.put("enabled", on);
            /* 手动重新启用时把卡死标记清掉，给用户一次重试机会 */
            if (on) m.put("pending", false);
        } catch (Throwable ignored) {
        }
        writeMeta(ctx, meta);
    }

    static void setName(Context ctx, String id, String name) {
        JSONObject meta = readMeta(ctx);
        JSONObject m = metaOf(meta, safeId(id));
        try { m.put("name", name == null ? "" : name); } catch (Throwable ignored) { }
        writeMeta(ctx, meta);
    }

    /** 开始加载某个源：先打标记，成功后再清 */
    static void markPending(Context ctx, String id) {
        JSONObject meta = readMeta(ctx);
        JSONObject m = metaOf(meta, safeId(id));
        try { m.put("pending", true); } catch (Throwable ignored) { }
        writeMeta(ctx, meta);
    }

    static void clearPending(Context ctx, String id) {
        JSONObject meta = readMeta(ctx);
        JSONObject m = metaOf(meta, safeId(id));
        try { m.put("pending", false); } catch (Throwable ignored) { }
        writeMeta(ctx, meta);
    }

    /* ---------------- 工具 ---------------- */

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
        return bo.toByteArray();
    }
}
