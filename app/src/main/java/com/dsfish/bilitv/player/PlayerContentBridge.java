package com.dsfish.bilitv.player;

import android.text.TextUtils;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;

/**
 * 播放内容切换桥：
 * - 右侧播放列表 / 自动连播回调（PlaylistController.Host）
 * - 画面标题提供者（PlayerOverlayController.TitleProvider）
 * - 换分 P / 换视频时的状态清理与重新取流
 */
final class PlayerContentBridge implements PlaylistController.Host,
        PlayerOverlayController.TitleProvider {

    private final PlayerActivity activity;
    private final PlayerSession session;
    private final PlayerViewportController viewport;

    private PlaylistController playlist;
    private PlayerPlaybackEngine engine;
    private PlayerOverlayController overlay;
    private PlayerDanmakuController danmaku;
    private PlayerHistoryReporter historyReporter;

    PlayerContentBridge(PlayerActivity activity, PlayerSession session,
                        PlayerViewportController viewport) {
        this.activity = activity;
        this.session = session;
        this.viewport = viewport;
    }

    void attach(PlaylistController playlist, PlayerPlaybackEngine engine,
                PlayerOverlayController overlay, PlayerDanmakuController danmaku,
                PlayerHistoryReporter historyReporter) {
        this.playlist = playlist;
        this.engine = engine;
        this.overlay = overlay;
        this.danmaku = danmaku;
        this.historyReporter = historyReporter;
    }

    void attachPlaylist(PlaylistController playlist) {
        this.playlist = playlist;
    }

    /** 画面比例 / 显示方式统一交给 viewport；各调用点走这里，避免重复处理。 */
    void applyAspect() {
        viewport.applyAspect();
    }

    /** 右侧面板：播放列表（按 P）+ 相关视频。单 P 视频没有分 P 时整个面板就是相关视频 */
    @Override
    public void playPage(int page) {
        if (playlist.isPagesEmpty()) return;
        BiliApi.Pg target = playlist.findPage(page);
        if (target == null) return;
        if (!TextUtils.isEmpty(target.bvid) && !target.bvid.equals(session.bvid)) {
            // 合集：换一集就是换一个视频（列表会跟着重新拉）
            playlist.hide();
            playVideo(target.bvid, target.part);
            return;
        }
        playlist.setCurPage(page);
        playlist.hide();
        historyReporter.stop();
        applyAspect();
        engine.stopForReload();                // 旧流立刻停掉：别让用户对着「还在播的旧画面」按空键
        session.historyAid = 0;
        viewport.clearSourceSize();
        session.cid = target.cid;
        session.totalDurationMs = target.durationMs;
        overlay.resetTimeTextCache();
        engine.resetForNewItem();       // 新的一条流重新给 HEVC 一次机会，别把上一条的进度带过来
        session.prepared = false;
        danmaku.resetVideoState();
        overlay.showInfo("");
        overlay.showHud("P" + page + (TextUtils.isEmpty(target.part) ? "" : " " + target.part));
        engine.load();
    }

    /** 充电专属视频被拦截后跳到下一条：优先下一 P / 合集下一集，否则播相关推荐第一条。 */
    void skipUpowerExclusive() {
        if (session.destroyed) return;
        if (playlist.hasNextItem()) {
            playPage(playlist.getCurPage() + 1);
            return;
        }
        final String curBvid = session.bvid;
        playlist.requestFirstRelated(new PlaylistController.OnFirstRelated() {
            @Override
            public void onFirstRelated(CardItem item) {
                if (!isAlive()) return;
                if (item == null || TextUtils.isEmpty(item.bvid)
                        || item.bvid.equals(curBvid)) {
                    overlay.showInfo("该视频为充电专属，没有下一条可播放");
                    return;
                }
                playVideo(item.bvid, item.title);
            }
        });
    }

    /** 在当前界面里换一个视频继续播（相关推荐点选） */
    @Override
    public void playVideo(String newBvid, String newTitle) {
        if (TextUtils.isEmpty(newBvid)) return;
        playlist.hide();
        historyReporter.stop();
        applyAspect();                  // 换视频先恢复默认画面框，竖屏回调会再按实际比例收窄
        engine.stopForReload();
        session.historyAid = 0;
        viewport.clearSourceSize();
        session.bvid = newBvid;
        session.title = newTitle;
        if (!TextUtils.isEmpty(newTitle)) activity.setTitle(newTitle);
        session.cid = 0;
        session.totalDurationMs = 0;
        overlay.resetTimeTextCache();
        engine.resetForNewItem();       // 新的一条流重新给 HEVC 一次机会，别把上一条的进度带过来
        session.prepared = false;
        // 换了视频：清空旧分 P 与相关推荐缓存，取消自动连播；UP 主 mid 也清掉按新 bvid 再查
        playlist.resetForVideo();
        session.upMid = 0;
        danmaku.resetVideoState();
        overlay.showInfo("");
        engine.load();
    }

    // ================= PlaylistController.Host =================

    @Override
    public boolean isVideoMode() {
        return session.isVideo();
    }

    @Override
    public String getBvid() {
        return session.bvid;
    }

    @Override
    public void setUpMid(long mid) {
        session.upMid = mid;
    }

    @Override
    public void showHud(String text) {
        overlay.showHud(text);
    }

    @Override
    public boolean isAlive() {
        return !session.destroyed && !activity.isFinishing();
    }

    // ================= PlayerOverlayController.TitleProvider =================

    @Override
    public String baseTitle() {
        return session.title;
    }

    @Override
    public int currentPage() {
        return playlist.getCurPage();
    }

    @Override
    public int pageCount() {
        return playlist.getPageCount();
    }

    @Override
    public boolean pagesIsSeason() {
        return playlist.isPagesSeason();
    }

    /** 当前播放内容的完整标题：合集时带上「第 N 集 分集名」 */
    @Override
    public String fullTitle() {
        return playlist.fullTitle(session.title);
    }
}