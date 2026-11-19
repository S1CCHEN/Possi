package com.github.catvod.utils;

import java.io.File;

/**
 * Possi · CatVod 缓存目录
 *
 * CatVod 系 spider 会把下载缓存、cookie、日志往 Path 指向的目录里塞。
 * 加固包同样把它当宿主提供的类，这里给一份最小可用实现：
 * set() 由 SpiderHost 在加载 jar 后立刻调一次，指向 App 的 files 目录。
 */
public final class Path {

    private static File root;

    private Path() {
    }

    public static void set(File file) {
        root = file;
        ensure();
    }

    public static void set(String path) {
        set(path == null ? null : new File(path));
    }

    public static File get() {
        ensure();
        return root;
    }

    public static File root() {
        return get();
    }

    public static File cache() {
        return dir("cache");
    }

    public static File jar() {
        return new File(get(), "spider.jar");
    }

    public static File so() {
        return dir("so");
    }

    public static File dir(String name) {
        File f = new File(get(), name);
        if (!f.exists()) f.mkdirs();
        return f;
    }

    public static File file(String name) {
        return new File(get(), name);
    }

    private static void ensure() {
        if (root == null) root = new File(System.getProperty("java.io.tmpdir", "/data/local/tmp"));
        if (!root.exists()) root.mkdirs();
    }
}
