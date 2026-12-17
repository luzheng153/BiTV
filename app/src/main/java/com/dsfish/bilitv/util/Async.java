package com.dsfish.bilitv.util;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 极简异步执行器：后台线程跑请求，主线程回调 */
public class Async {

    public interface Task<T> {
        T run() throws Exception;
    }

    public interface Callback<T> {
        void onSuccess(T data);

        void onError(Exception e);
    }

    /** 「用户等着看结果」的请求：列表分页、取流、弹幕（4 线程，2GB 盒子上别再加） */
    private static final ExecutorService POOL =
            Executors.newFixedThreadPool(4, named("bilitv-async"));
    /**
     * 没人等结果的活儿：看片进度上报、缓存清理。
     * 单独一条线程，否则上报把 4 个槽占满时，列表和取流会排队（表现为「按了没反应」）。
     */
    private static final ExecutorService FIRE =
            Executors.newSingleThreadExecutor(named("bilitv-bg"));
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static java.util.concurrent.ThreadFactory named(final String prefix) {
        return new java.util.concurrent.ThreadFactory() {
            private int n;

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, prefix + "-" + (++n));
                t.setDaemon(true);
                return t;
            }
        };
    }

    /** 只跑不管结果：异常写日志，不回调主线程 */
    public static void fire(final Task<?> task) {
        FIRE.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    task.run();
                } catch (Exception e) {
                    android.util.Log.w("BiliTV", "bg task failed: " + e.getMessage());
                }
            }
        });
    }

    /**
     * 独立一次性线程：既不占 4 线程池的槽位，也不排在 FIRE 单线程队列里。
     * 给「又慢又长、还可能被主动取消」的活儿用（CDN 测速）。
     */
    public static void detached(final Task<?> task) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    task.run();
                } catch (Exception e) {
                    android.util.Log.w("BiliTV", "bg task failed: " + e.getMessage());
                }
            }
        }, "bilitv-detached");
        t.setDaemon(true);
        t.start();
    }

    public static <T> void go(final Task<T> task, final Callback<T> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final T result = task.run();
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onSuccess(result);
                        }
                    });
                } catch (final Exception e) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onError(e);
                        }
                    });
                }
            }
        });
    }
}
