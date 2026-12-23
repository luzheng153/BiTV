package com.dsfish.bilitv.util;

import java.util.Set;

/**
 * 首页推荐源过滤与补页策略（纯逻辑，方便单测）。
 * Web/桌面端：过滤广告、直播、番剧等，仅保留普通 av 视频；
 * 过滤后不足 12 个自动再拉下一页，两页合并去重后最多 20 个。
 */
public final class RecommendRules {

    public static final int WEB_MIN_COUNT = 12;
    public static final int WEB_MAX_COUNT = 20;
    public static final int WEB_MAX_REQUESTS = 2;

    private RecommendRules() {
    }

    /**
     * 是否接受这条推荐候选；接受时把 bvid 记入 seen 用于去重。
     *
     * @param gotoName 接口 goto/card_goto 字段
     * @param hasAd    是否带 ad_info 广告对象
     * @param bvid     视频 BV 号
     * @param seen     已接受过的 bvid 集合
     */
    public static boolean acceptCandidate(String gotoName, boolean hasAd,
                                          String bvid, Set<String> seen) {
        if (!"av".equals(gotoName)) return false;
        if (hasAd) return false;
        if (bvid == null || bvid.isEmpty()) return false;
        return seen.add(bvid);
    }

    /**
     * Web/桌面推荐是否还要继续请求下一页。
     *
     * @param requestsUsed 已经发起的请求数
     * @param collected    当前已收集的可用视频数
     */
    public static boolean shouldFetchWebNext(int requestsUsed, int collected) {
        return requestsUsed < WEB_MAX_REQUESTS && collected < WEB_MIN_COUNT;
    }
}