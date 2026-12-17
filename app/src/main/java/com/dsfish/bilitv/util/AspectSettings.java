package com.dsfish.bilitv.util;

/** 播放画面比例 / 显示方式偏好 */
public class AspectSettings {

    public static final String K_ASPECT = "video_aspect";

    /** 0 自适应 / 1 拉伸铺满 / 2 裁剪铺满 / 3 4:3 */
    public static final String[] NAMES = {
            "自适应（原比例）", "拉伸铺满", "裁剪铺满", "4:3"
    };

    public static int index() {
        int i = (int) Sp.getLong(K_ASPECT, 0);
        if (i < 0 || i >= NAMES.length) i = 0;
        return i;
    }

    public static void save(int idx) {
        if (idx < 0) idx = 0;
        if (idx >= NAMES.length) idx = NAMES.length - 1;
        Sp.putLong(K_ASPECT, idx);
    }

    public static String summary() {
        return "画面 " + NAMES[index()].replace("（原比例）", "");
    }
}
