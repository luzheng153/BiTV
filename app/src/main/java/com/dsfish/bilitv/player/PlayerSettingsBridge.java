package com.dsfish.bilitv.player;

import com.dsfish.bilitv.util.DmSettings;
import com.dsfish.bilitv.util.PlaybackSpeed;
import com.dsfish.bilitv.util.Sp;

import java.util.List;

/**
 * 播放设置桥：把播放引擎、弹幕、字幕、画面比例暴露给 PlayerSettingsController。
 * 只负责转发和持久化偏好，不构建 UI。
 */
final class PlayerSettingsBridge implements PlayerSettingsController.Host {

    private final PlayerSession session;
    private final PlayerPlaybackEngine engine;
    private final PlayerOverlayController overlay;
    private final PlayerDanmakuController danmaku;
    private final PlayerSubtitleController subtitles;
    private final PlayerContentBridge contentBridge;

    PlayerSettingsBridge(PlayerSession session, PlayerPlaybackEngine engine,
                         PlayerOverlayController overlay, PlayerDanmakuController danmaku,
                         PlayerSubtitleController subtitles, PlayerContentBridge contentBridge) {
        this.session = session;
        this.engine = engine;
        this.overlay = overlay;
        this.danmaku = danmaku;
        this.subtitles = subtitles;
        this.contentBridge = contentBridge;
    }

    @Override
    public boolean isLive() {
        return session.isLive();
    }

    @Override
    public int getCodecPref() {
        return engine.getCodecPref();
    }

    @Override
    public void setCodecPref(int codec) {
        engine.setCodecPref(codec);
        Sp.put(PlayerSession.PREF_CODEC, String.valueOf(codec));
    }

    @Override
    public List<Integer> getVideoQns() {
        return engine.getVideoQns();
    }

    @Override
    public int getQnIndex() {
        return engine.getQnIndex();
    }

    @Override
    public void setQnIndex(int index) {
        engine.setQnIndex(index);
    }

    @Override
    public boolean hasSessionAudioOverride() {
        return engine.hasSessionAudioOverride();
    }

    @Override
    public void clearSessionAudioOverride() {
        engine.clearSessionAudioOverride();
    }

    @Override
    public void applyAspect() {
        contentBridge.applyAspect();
    }

    @Override
    public void applyDanmakuSettings() {
        danmaku.applySettings(DmSettings.on(), DmSettings.sizeSp(),
                DmSettings.alpha(), DmSettings.max());
    }

    @Override
    public void applyPlaybackSpeed(int index) {
        if (session.player != null && !session.isLive()) {
            session.player.setPlaybackSpeed(PlaybackSpeed.valueAt(index));
        }
    }

    @Override
    public List<String> getSubtitleLabels() {
        return subtitles == null ? null : subtitles.labels();
    }

    @Override
    public int getSubtitleSelection() {
        return subtitles == null ? 0 : subtitles.selection();
    }

    @Override
    public void setSubtitleSelection(int index) {
        if (subtitles != null) subtitles.setSelection(index);
    }

    @Override
    public void showHud(String text) {
        overlay.showHud(text);
    }

    @Override
    public boolean hasPlayer() {
        return session.player != null;
    }

    @Override
    public boolean isPrepared() {
        return session.prepared;
    }

    @Override
    public long getCurrentPositionMs() {
        return session.player == null ? 0 : session.player.getCurrentPosition();
    }

    @Override
    public void setPendingSeekMs(long ms) {
        engine.setPendingSeekMs(ms);
    }

    @Override
    public void clearLiveReloadState() {
        engine.clearLiveReloadState();
    }

    @Override
    public void stopForReload() {
        engine.stopForReload();
    }

    @Override
    public void load() {
        engine.load();
    }
}