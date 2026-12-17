package com.dsfish.bilitv.util;

/**
 * 弹幕设置（全局，跨播放记住）。
 * 主页「设置」和播放中菜单键面板改的是同一份数据。
 */
public class DmSettings {

    private static final String K_ON = "dm_on";
    private static final String K_SIZE = "dm_size";
    private static final String K_ALPHA = "dm_alpha";
    private static final String K_MAX = "dm_max";

    /** 字号候选（sp） */
    public static final int[] SIZES = {18, 24, 30, 36};
    public static final String[] SIZE_NAMES = {"小（18）", "标准（24）", "大（30）", "特大（36）"};
    /** 透明度候选（百分比） */
    public static final int[] ALPHAS = {100, 80, 60, 40};
    public static final String[] ALPHA_NAMES = {"100%（不透明）", "80%", "60%", "40%"};
    /** 同屏条数上限候选 */
    public static final int[] MAXES = {3, 5, 10, 15, 20};
    public static final String[] MAX_NAMES = {"3 条", "5 条", "10 条（默认）", "15 条", "20 条"};

    public static final String[] ON_NAMES = {"开启", "关闭"};

    public static final boolean DEF_ON = true;
    public static final int DEF_SIZE = 24;
    public static final int DEF_ALPHA = 80;
    public static final int DEF_MAX = 10;

    public static boolean on() {
        return Sp.getBool(K_ON, DEF_ON);
    }

    public static int sizeSp() {
        return (int) Sp.getLong(K_SIZE, DEF_SIZE);
    }

    public static int alpha() {
        return (int) Sp.getLong(K_ALPHA, DEF_ALPHA);
    }

    public static int max() {
        int m = (int) Sp.getLong(K_MAX, DEF_MAX);
        return m <= 0 ? DEF_MAX : m;
    }

    public static int sizeIndex() {
        return indexOf(SIZES, sizeSp());
    }

    public static int alphaIndex() {
        return indexOf(ALPHAS, alpha());
    }

    public static int maxIndex() {
        return indexOf(MAXES, max());
    }

    public static int onIndex() {
        return on() ? 0 : 1;
    }

    private static int indexOf(int[] arr, int v) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == v) return i;
        }
        return 0;
    }

    /** 一次性保存四项（下标来自 OptionPanel 的选中项） */
    public static void save(int onIdx, int sizeIdx, int alphaIdx, int maxIdx) {
        Sp.putBool(K_ON, onIdx == 0);
        Sp.putLong(K_SIZE, SIZES[clamp(sizeIdx, SIZES.length)]);
        Sp.putLong(K_ALPHA, ALPHAS[clamp(alphaIdx, ALPHAS.length)]);
        Sp.putLong(K_MAX, MAXES[clamp(maxIdx, MAXES.length)]);
    }

    private static int clamp(int idx, int len) {
        if (idx < 0) return 0;
        return idx >= len ? len - 1 : idx;
    }

    /** 一句话摘要，给 HUD 用 */
    public static String summary() {
        if (!on()) return "弹幕关闭";
        return "弹幕 " + sizeSp() + "sp · 透明度 " + alpha() + "% · 上限 " + max() + " 条";
    }
}
