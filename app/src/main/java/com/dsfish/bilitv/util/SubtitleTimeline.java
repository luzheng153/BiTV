package com.dsfish.bilitv.util;

/**
 * 字幕时间轴查找（纯逻辑，可单测）：
 * 给定按开始时间升序排列的字幕区间，返回 posMs 所在字幕的下标；没有则返回 -1。
 */
public final class SubtitleTimeline {

    private SubtitleTimeline() {
    }

    public static int find(long posMs, long[] starts, long[] ends) {
        if (starts == null || ends == null || starts.length == 0
                || starts.length != ends.length) {
            return -1;
        }
        int lo = 0;
        int hi = starts.length - 1;
        int candidate = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (starts[mid] <= posMs) {
                candidate = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        if (candidate < 0) return -1;
        long start = starts[candidate];
        long end = ends[candidate];
        if (end > start && posMs < end) return candidate;
        return -1;
    }
}