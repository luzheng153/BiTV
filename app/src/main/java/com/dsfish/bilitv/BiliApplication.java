package com.dsfish.bilitv;

import android.app.Application;

import com.bumptech.glide.Glide;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.load.engine.bitmap_recycle.LruBitmapPool;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;
import com.bumptech.glide.load.engine.cache.LruResourceCache;

/**
 * 给电视盒子设置明确的 Glide 缓存上限，避免默认按堆比例分配过大缓存，
 * 长列表来回浏览时减少 GC 抖动和 OOM 风险。
 */
public class BiliApplication extends Application {

    private static final String GLIDE_DISK_DIR = "image_manager_disk_cache";
    private static final long MEMORY_CACHE_BYTES = 20L * 1024 * 1024;
    private static final long BITMAP_POOL_BYTES = 32L * 1024 * 1024;
    private static final long DISK_CACHE_BYTES = 80L * 1024 * 1024;

    @Override
    public void onCreate() {
        super.onCreate();
        GlideBuilder builder = new GlideBuilder()
                .setMemoryCache(new LruResourceCache(MEMORY_CACHE_BYTES))
                .setBitmapPool(new LruBitmapPool(BITMAP_POOL_BYTES))
                .setDiskCache(new InternalCacheDiskCacheFactory(
                        this, GLIDE_DISK_DIR, DISK_CACHE_BYTES));
        Glide.init(this, builder);
    }
}