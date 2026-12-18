package com.possi.tvbox;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;

import java.io.File;

/**
 * 点播视频磁盘缓存（EXO）。
 *
 * 影视仓默认开了 DATA_DISK_CACHE：看过的分片落盘，二次拖动 / 回看直接读本地；
 * 弱网下也能靠提前落盘的缓冲把 4K 流稳住。这里用 Media3 的 SimpleCache 做同一件事，
 * 上限 512MB，LRU 自动淘汰；关掉开关后新请求不再写盘，清缓存会整目录删掉。
 */
@UnstableApi
final class MediaCache {

    private static final long MAX_BYTES = 512L * 1024L * 1024L;
    private static SimpleCache cache;
    private static File dir;

    private MediaCache() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(MainActivity.PREFS_SETTINGS, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context ctx) {
        return prefs(ctx).getBoolean("videoCache", true);
    }

    static synchronized SimpleCache get(Context ctx) {
        if (cache != null) return cache;
        dir = new File(ctx.getCacheDir(), "exo-cache");
        if (!dir.exists()) dir.mkdirs();
        try {
            cache = new SimpleCache(dir, new LeastRecentlyUsedCacheEvictor(MAX_BYTES),
                    new StandaloneDatabaseProvider(ctx));
            return cache;
        } catch (Throwable t) {
            /* 曾经有别的 SimpleCache 实例占着目录（理论上同进程只有一个），
               把目录清掉再建一次；还不行就不走缓存，不能因为缓存把播放拖死 */
            try {
                deleteChildren(dir);
                cache = new SimpleCache(dir, new LeastRecentlyUsedCacheEvictor(MAX_BYTES),
                        new StandaloneDatabaseProvider(ctx));
                return cache;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    static DataSource.Factory wrap(Context ctx, DataSource.Factory upstream) {
        try {
            SimpleCache c = get(ctx);
            if (c == null) return upstream;
            return new CacheDataSource.Factory()
                    .setCache(c)
                    .setUpstreamDataSourceFactory(upstream)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
        } catch (Throwable t) {
            return upstream;
        }
    }

    static long size(Context ctx) {
        try {
            SimpleCache c = get(ctx);
            if (c != null) return c.getCacheSpace();
            return dirBytes(new File(ctx.getCacheDir(), "exo-cache"));
        } catch (Throwable t) {
            return 0L;
        }
    }

    static synchronized void clear(Context ctx) {
        try {
            if (cache != null) {
                cache.release();
                cache = null;
            }
        } catch (Throwable ignored) {
        }
        try {
            deleteChildren(new File(ctx.getCacheDir(), "exo-cache"));
        } catch (Throwable ignored) {
        }
    }

    private static long dirBytes(File f) {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        long n = 0;
        File[] cs = f.listFiles();
        if (cs != null) for (File c : cs) n += dirBytes(c);
        return n;
    }

    private static void deleteChildren(File f) {
        if (f == null || !f.exists()) return;
        File[] cs = f.listFiles();
        if (cs == null) return;
        for (File c : cs) {
            if (c.isDirectory()) deleteChildren(c);
            //noinspection ResultOfMethodCallIgnored
            c.delete();
        }
    }
}
