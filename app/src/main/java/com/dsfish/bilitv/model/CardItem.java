package com.dsfish.bilitv.model;

/** 通用卡片模型：推荐视频 / 动态里的视频 / 直播间 / 番剧剧集 都用这个 */
public class CardItem {

    public static final int TYPE_VIDEO = 0;
    public static final int TYPE_LIVE = 1;
    public static final int TYPE_TEXT = 2;
    public static final int TYPE_ZONE = 3;
    /** 搜索结果里的 UP 主（点击进个人空间） */
    public static final int TYPE_USER = 4;
    /** 收藏夹（点击进收藏夹里的视频列表） */
    public static final int TYPE_FOLDER = 5;

    public int type = TYPE_VIDEO;

    /** 视频 */
    public String bvid;
    /** 推荐条目的原始 aid（不感兴趣反馈要用；普通列表可为 0） */
    public long aid;
    /** 推荐条目的 track_id / goto：原样上报，缺失时为空字符串 */
    public String recTrackId;
    public String recGoto;
    public long cid;
    /** UP 主 id（用于进入个人空间） */
    public long mid;
    /** 收藏夹：media_id（接口里的完整 id） */
    public long mediaId;
    /** 收藏夹：是否私密 */
    public boolean priv;
    /** 收藏夹里的失效视频（attr != 0）：能显示，点击不播 */
    public boolean invalid;
    /** 番剧/影视：season_id */
    public long seasonId;
    /** 番剧/影视：单集 ep_id */
    public long epId;
    /** 分区入口：分区 id */
    public int zoneId;

    /** 直播 */
    public long roomId;
    public boolean living;

    public String title;
    public String cover;
    public String author;
    public String duration;      // 已格式化的时长 / 观看数
    public String badge;         // 角标（右下）：直播中 / 时长 / 更新信息
    public String corner;        // 角标（右上）：会员 / 付费 / 预告 等
    /** 排行榜名次（>0 才显示） */
    public int rank;

    /** 历史记录：最后观看时间（unix 秒，>0 时卡片显示「今天 20:15」这类时间） */
    public long watchAt;
    /** 历史记录：上次看到的位置（毫秒，>0 时点击卡片进入播放会跳到这里继续看；已看完为 0） */
    public long progressMs;

    /** 搜索结果：视频发布时间（unix 秒，>0 时副标题显示发布时间） */
    public long pubAt;

    /** 动态专属：纯文字内容、是否已关注等 */
    public String text;
    public long dynId;

    public boolean isLive() {
        return type == TYPE_LIVE;
    }

    /** 番剧/影视条目 */
    public boolean isPgc() {
        return seasonId > 0 || epId > 0;
    }
}
