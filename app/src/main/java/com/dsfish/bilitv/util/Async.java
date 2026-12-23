package com.dsfish.bilitv.util;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** 极简异步执行器：后台线程跑请求，主线程回调 */
public class Async {

    public interface Task<T> {
        T run() throws Exception;
    }

    public interface Callback<T> {
        void onSuccess(T data);

        void onError(Exception e);
    }

    /** 可取消的异步任务句柄：cancel 会中断工作线程、取消正在执行的 OkHttp 请求并阻止回调。 */
    public static final class Job {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile Thread runner;

        public boolean isCancelled() {
            return cancelled.get();
        }

        void attach(Thread thread) {
            runner = thread;
            if (cancelled.get()) {
                ActiveCalls.cancelForThread(thread);
                thread.interrupt();
            }
        }

        void detach() {
            runner = null;
        }

        public void cancel() {
            if (!cancelled.compareAndSet(false, true)) return;
            Thread t = runner;
            if (t != null) {
                ActiveCalls.cancelForThread(t);
                t.interrupt();
            }
        }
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
                    com.dsfish.bilitv.AppLog.w("BiliTV", "bg task failed: " + e.getMessage());
                }
            }
        });
    }

    /**
     * 独立一次性线程：既不占 4 线程池的槽位，也不排在 FIRE 单线程队列里。
     * 给「又慢又长、还可能被主动取消」的活儿用（CDN 测速）。
     */
    public static Job detached(final Task<?> task) {
        final Job job = new Job();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                if (job.isCancelled()) return;
                job.attach(Thread.currentThread());
                try {
                    if (job.isCancelled()) return;
                    task.run();
                } catch (Exception e) {
                    if (!job.isCancelled()) {
                        com.dsfish.bilitv.AppLog.w("BiliTV", "bg task failed: " + e.getMessage());
                    }
                } finally {
                    job.detach();
                    Thread.interrupted();   // 清掉取消时打的中断标记
                }
            }
        }, "bilitv-detached");
        t.setDaemon(true);
        t.start();
        return job;
    }

    /** Activity 已销毁 / 正在结束时不回调，避免退出页面后更新 UI 或弹 Toast */
    public static boolean isAlive(android.app.Activity owner) {
        return owner != null && !owner.isFinishing() && !owner.isDestroyed();
    }

    /** 带生命周期保护的异步调用：回调回到主线程前检查 Activity 是否还活着 */
    public static <T> Job go(final android.app.Activity owner, final Task<T> task,
                             final Callback<T> cb) {
        return go(task, new Callback<T>() {
            @Override
            public void onSuccess(T data) {
                if (isAlive(owner)) cb.onSuccess(data);
            }

            @Override
            public void onError(Exception e) {
                if (isAlive(owner)) cb.onError(e);
            }
        });
    }

    public static <T> Job go(final Task<T> task, final Callback<T> cb) {
        final Job job = new Job();
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                if (job.isCancelled()) return;
                job.attach(Thread.currentThread());
                try {
                    final T result = task.run();
                    if (job.isCancelled()) return;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!job.isCancelled()) cb.onSuccess(result);
                        }
                    });
                } catch (final Exception e) {
                    if (job.isCancelled()) return;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!job.isCancelled()) cb.onError(e);
                        }
                    });
                } finally {
                    job.detach();
                    Thread.interrupted();   // 清掉取消时打的中断标记，线程回池后继续复用
                }
            }
        });
        return job;
    }
}

