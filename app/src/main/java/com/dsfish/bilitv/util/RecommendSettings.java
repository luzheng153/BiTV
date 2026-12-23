package com.dsfish.bilitv.util;

/**
 * 首页推荐来源偏好。参数参考 PiliPlus（github.com/bggRGjQaUbCoE/PiliPlus）
 * 的 RcmdSource：App 端 / Web 端 / 桌面端 / PC。
 *
 * - App 端：https://app.bilibili.com/x/v2/feed/index（需 App 端请求头，无 bvid 时 av 转 BV）
 * - Web 端：/x/web-interface/wbi/index/top/feed/rcmd（V8 网页首页参数，WBI 签名）
 * - 桌面端：同一个网页接口，但按官方 Windows 客户端参数请求（V1 / plat=1 / ps=30，默认）
 */
public class RecommendSettings {

    public static final String K_RCMD_SOURCE = "rcmd_source";
    /** 0 = App 端，1 = Web 端，2 = 桌面端 / PC（默认）。 */
    public static final int DEFAULT_INDEX = 2;

    public static final String[] NAMES = {"App 端", "Web 端", "桌面端 / PC（默认）"};

    public static int index() {
        int i = (int) Sp.getLong(K_RCMD_SOURCE, DEFAULT_INDEX);
        if (i < 0 || i >= NAMES.length) i = DEFAULT_INDEX;
        return i;
    }

    public static void save(int idx) {
        if (idx < 0 || idx >= NAMES.length) idx = DEFAULT_INDEX;
        Sp.putLong(K_RCMD_SOURCE, idx);
    }

    public static String summary() {
        return "推荐 " + NAMES[index()].replace("（默认）", "");
    }
}
