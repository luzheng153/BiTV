package com.dsfish.bilitv.ui;

/**
 * 首页非首屏控制器按需获取。
 *
 * 启动阶段只创建推荐流必需的对象；直播 / 热门 / 排行榜 / 搜索菜单在第一次真正用到时再创建，
 * 让首屏推荐请求更早发出。*IfCreated 用于切 Tab 时只隐藏已经存在过的菜单，避免为了隐藏而反向触发创建。
 */
interface HomeControllerProvider {
    LiveTabController live();

    HotController hot();

    RankController rank();

    SearchController search();

    LiveTabController liveIfCreated();

    HotController hotIfCreated();

    RankController rankIfCreated();

    SearchController searchIfCreated();
}