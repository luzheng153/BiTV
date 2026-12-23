package com.dsfish.bilitv.util;

import java.util.Locale;

/**
 * 播放倍速偏好：只存一份全局偏好，点播生效；直播固定 1.0x。
 * 纯逻辑部分（档位换算与最近档位匹配）可单测。
 */
public final class PlaybackSpeed {

    public static final float[] VALUES = {0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
    public static final String[] NAMES = {
            "0.75x", "1.0x（默认）", "1.25x", "1.5x", "2.0x"
    };
    private static final String KEY = "playback_speed";

    private PlaybackSpeed() {
    }

    /** 把任意浮点倍速匹配到最近的档位下标（默认 1.0x）。 */
    public static int indexOf(float value) {
        int best = 1;
        float minDiff = Float.MAX_VALUE;
        for (int i = 0; i < VALUES.length; i++) {
            float d = Math.abs(VALUES[i] - value);
            if (d < minDiff) {
                minDiff = d;
                best = i;
            }
        }
        return best;
    }

    /** 解析持久化的字符串（非法值回落到 1.0x）。 */
    public static int indexOf(String value) {
        if (value == null || value.isEmpty()) return 1;
        try {
            return indexOf(Float.parseFloat(value));
        } catch (Exception e) {
            return 1;
        }
    }

    public static float valueAt(int index) {
        if (index < 0 || index >= VALUES.length) return 1.0f;
        return VALUES[index];
    }

    public static String labelAt(int index) {
        if (index < 0 || index >= NAMES.length) return NAMES[1];
        return NAMES[index];
    }

    public static String summary() {
        return String.format(Locale.US, "%.2fx", value());
    }

    public static int index() {
        return indexOf(Sp.get(KEY, "1.0"));
    }

    public static float value() {
        return valueAt(index());
    }

    public static void save(int index) {
        Sp.put(KEY, String.format(Locale.US, "%.2f", valueAt(index)));
    }
}