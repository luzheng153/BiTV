package com.dsfish.bilitv.util;

import java.io.Closeable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 当前线程正在执行的阻塞型请求的取消钩子。
 * Http 在发起同步请求前绑定 OkHttp Call.cancel()，Async.Job.cancel() 按工作线程找到并调用它，
 * 这样切 Tab / 换视频后旧请求会立刻断开，而不是占着线程等到超时。
 */
public final class ActiveCalls {

    private static final ConcurrentHashMap<Thread, Set<Runnable>> ACTIVE = new ConcurrentHashMap<>();

    private ActiveCalls() {
    }

    public static Closeable bind(final Runnable cancel) {
        if (cancel == null) return new Closeable() {
            @Override
            public void close() {
            }
        };
        final Thread thread = Thread.currentThread();
        Set<Runnable> set = ACTIVE.get(thread);
        if (set == null) {
            set = Collections.newSetFromMap(new ConcurrentHashMap<Runnable, Boolean>());
            Set<Runnable> prev = ACTIVE.putIfAbsent(thread, set);
            if (prev != null) set = prev;
        }
        set.add(cancel);
        final Set<Runnable> owner = set;
        return new Closeable() {
            @Override
            public void close() {
                owner.remove(cancel);
                if (owner.isEmpty()) ACTIVE.remove(thread, owner);
            }
        };
    }

    public static void cancelForThread(Thread thread) {
        if (thread == null) return;
        Set<Runnable> set = ACTIVE.get(thread);
        if (set == null) return;
        for (Runnable r : new ArrayList<>(set)) {
            try {
                r.run();
            } catch (Exception ignored) {
            }
        }
    }
}