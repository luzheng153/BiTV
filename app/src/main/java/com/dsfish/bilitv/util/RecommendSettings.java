package com.dsfish.bilitv.util;

/**
 * 首页推荐来源偏好。参数参考 PiliPlus（github.com/bggRGjQaUbCoE/PiliPlus）
 * 的 RcmdSource：App 端 / Web 端 / 桌面端 / PC。
 *
 * - App 端：https://app.bilibili.com/x/v2/feed/index（默认，需 App 端请求头，无 bvid 时 av 转 BV）
 * - Web 端：/x/web-interface/wbi/index/top/feed/rcmd（V8 网页首页参数，WBI 签名）
 * - 桌面端：同一个网页接口，但按官方 Windows 客户端参数请求（V1 / plat=1 / ps=30）
 */
public class RecommendSettings {

    public static final String K_RCMD_SOURCE = "rcmd_source";

    public static final String[] NAMES = {"App 端（默认）", "Web 端", "桌面端 / PC"};

    public static int index() {
        int i = (int) Sp.getLong(K_RCMD_SOURCE, 0);
        if (i < 0 || i >= NAMES.length) i = 0;
        return i;
    }

    public static void save(int idx) {
        if (idx < 0) idx = 0;
        if (idx >= NAMES.length) idx = NAMES.length - 1;
        Sp.putLong(K_RCMD_SOURCE, idx);
    }

    public static String summary() {
        return "推荐 " + NAMES[index()].replace("（默认）", "");
    }
}
