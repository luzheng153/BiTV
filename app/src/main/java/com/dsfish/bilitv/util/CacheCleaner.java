package com.dsfish.bilitv.util;

import com.dsfish.bilitv.AppLog;

import android.content.Context;

import java.io.File;
import java.util.Locale;

/**
 * 缓存统计与清理。
 *
 * 盒子内置存储小（小米盒子4 上 /data 只剩 2GB 左右），封面图会一直往
 * Glide 的 image_manager_disk_cache 里堆，所以启动时检查一次体积，
 * 超过阈值就整个清掉；设置页也能手动清一次。
 *
 * 只在 cache 目录里动手，不碰 shared_prefs / files，登录态和偏好不受影响。
 */
public final class CacheCleaner {

    private static final String TAG = "BiliTV";

    /** 超过这个体积，启动时自动清理一次 */
    public static final long AUTO_CLEAN_BYTES = 200L * 1024 * 1024;

    private CacheCleaner() {
    }

    /** 当前缓存体积（内部 cache + 外部 cache） */
    public static long size(Context ctx) {
        if (ctx == null) return 0;
        long total = dirSize(ctx.getCacheDir());
        try {
            total += dirSize(ctx.getExternalCacheDir());
        } catch (Throwable ignored) {
        }
        return total;
    }

    /**
     * 启动时调用（子线程）：没到阈值就直接返回 0，到了才清。
     *
     * @return 释放的字节数，0 表示没清
     */
    public static long autoCleanIfNeeded(Context ctx) {
        if (ctx == null) return 0;
        try {
            long before = size(ctx);
            if (before < AUTO_CLEAN_BYTES) return 0;
            clear(ctx);
            long after = size(ctx);
            long freed = Math.max(0, before - after);
            AppLog.i(TAG, "cache auto clean " + mb(before) + "MB -> " + mb(after) + "MB");
            return freed;
        } catch (Throwable t) {
            AppLog.w(TAG, "cache auto clean failed", t);
            return 0;
        }
    }

    /** 立即清空缓存（子线程调用） */
    public static void clear(Context ctx) {
        if (ctx == null) return;
        // 先让 Glide 自己收尾，避免它一边读一边被删
        try {
            com.bumptech.glide.Glide.get(ctx).clearDiskCache();
        } catch (Throwable ignored) {
        }
        deleteChildren(ctx.getCacheDir());
        try {
            deleteChildren(ctx.getExternalCacheDir());
        } catch (Throwable ignored) {
        }
    }

    /** 1.2 GB / 340 MB / 12 KB */
    public static String format(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format(Locale.US, "%.1f GB", bytes / 1073741824.0);
        }
        if (bytes >= 1024L * 1024) {
            return String.format(Locale.US, "%.0f MB", bytes / 1048576.0);
        }
        return Math.max(1, bytes / 1024) + " KB";
    }

    private static long mb(long bytes) {
        return bytes / 1048576;
    }

    private static long dirSize(File dir) {
        if (dir == null || !dir.exists()) return 0;
        long total = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        for (File f : files) {
            if (f == null) continue;
            if (f.isDirectory()) total += dirSize(f);
            else total += f.length();
        }
        return total;
    }

    private static void deleteChildren(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f == null) continue;
            if (f.isDirectory()) {
                deleteChildren(f);
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            } else {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }
}


