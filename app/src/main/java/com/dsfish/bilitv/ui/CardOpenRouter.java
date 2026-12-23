package com.dsfish.bilitv.ui;

import android.app.Activity;
import android.text.TextUtils;
import android.widget.Toast;

import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.player.PlayerActivity;

/** 首页卡片点击后的页面路由：收藏夹 / 失效视频 / UP 主 / 直播 / 番剧 / 普通视频。 */
final class CardOpenRouter {

    private CardOpenRouter() {
    }

    static void open(Activity activity, CardItem item) {
        if (item.type == CardItem.TYPE_FOLDER) {
            // 收藏夹：进去看这个夹子里的视频
            FavActivity.start(activity, item.mediaId, item.title);
            return;
        }
        if (item.invalid) {
            Toast.makeText(activity, "该视频已失效", Toast.LENGTH_SHORT).show();
            return;
        }
        if (item.type == CardItem.TYPE_USER) {
            // 搜索到的 UP 主：进个人空间
            SpaceActivity.start(activity, item.mid, item.title);
            return;
        }
        if (item.isLive()) {
            PlayerActivity.startLive(activity, item.roomId, item.title);
            return;
        }
        if (item.isPgc()) {
            // 番剧/影视：先进详情页选集；历史卡片带上已看进度，选中上次那集时续播
            if (item.seasonId > 0) {
                SeasonActivity.start(activity, item.seasonId, item.title, item.progressMs);
            } else {
                SeasonActivity.startByEp(activity, item.epId, item.title, item.progressMs);
            }
            return;
        }
        if (item.type == CardItem.TYPE_VIDEO && !TextUtils.isEmpty(item.bvid)) {
            // 历史卡片带进度：进入播放后直接跳到上次看到的位置（已看完时 progressMs=0，从头播）
            PlayerActivity.startVideo(activity, item.bvid, item.title, item.mid,
                    item.cid, item.progressMs);
            return;
        }
        Toast.makeText(activity, "该动态暂不支持播放", Toast.LENGTH_SHORT).show();
    }
}