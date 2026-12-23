package com.dsfish.bilitv.player;

import android.app.Activity;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Sp;
import com.dsfish.bilitv.util.SubtitleTimeline;

import java.util.ArrayList;
import java.util.List;

/**
 * 字幕会话：按当前 bvid / cid / ep_id 拉取 B 站 CC / AI 字幕轨道，按用户偏好加载并逐帧显示。
 * 仅点播支持；直播直接隐藏。拉取失败静默忽略，不影响播放。
 */
final class PlayerSubtitleController {

    private static final String PREF = "subtitle_pref";   // "" 关闭 / "auto" 自动 / 语言 lan
    private static final String AUTO = "auto";

    private final Activity activity;
    private final TextView view;

    private final List<BiliApi.SubtitleTrack> tracks = new ArrayList<>();
    private final List<BiliApi.SubtitleCue> cues = new ArrayList<>();
    private long[] cueStarts = new long[0];
    private long[] cueEnds = new long[0];

    private Async.Job listJob;
    private Async.Job cueJob;
    private String loadedKey = "";
    private String loadedLan = "";
    private String shownText = "";

    PlayerSubtitleController(Activity activity, TextView view) {
        this.activity = activity;
        this.view = view;
    }

    /** 新视频 / 新分 P / 新番剧集就绪时调用；相同内容不会重复请求。 */
    void loadFor(String bvid, long cid, long epId, boolean live) {
        if (live || view == null) {
            clearAll();
            return;
        }
        String key = (bvid == null ? "" : bvid) + "|" + cid + "|" + epId;
        if (key.equals(loadedKey)) return;
        loadedKey = key;
        tracks.clear();
        clearCues();
        cancelJobs();
        final String reqKey = key;
        final String reqBvid = bvid == null ? "" : bvid;
        final long reqCid = cid;
        final long reqEpId = epId;
        listJob = Async.go(activity, new Async.Task<List<BiliApi.SubtitleTrack>>() {
            @Override
            public List<BiliApi.SubtitleTrack> run() throws Exception {
                return BiliApi.subtitleTracks(reqBvid, reqCid, reqEpId);
            }
        }, new Async.Callback<List<BiliApi.SubtitleTrack>>() {
            @Override
            public void onSuccess(List<BiliApi.SubtitleTrack> list) {
                if (dead() || !reqKey.equals(loadedKey)) return;
                tracks.clear();
                if (list != null) tracks.addAll(list);
                applyPreference();
            }

            @Override
            public void onError(Exception e) {
                if (!reqKey.equals(loadedKey)) return;
                com.dsfish.bilitv.AppLog.i("BiliTV", "subtitle list failed: " + e.getMessage());
            }
        });
    }

    /** 设置面板里的字幕选项：关闭 / 自动 / 各语言轨道。 */
    List<String> labels() {
        List<String> out = new ArrayList<>();
        out.add("关闭（默认）");
        out.add("自动（中文优先）");
        for (BiliApi.SubtitleTrack t : tracks) {
            out.add(TextUtils.isEmpty(t.label) ? t.lan : t.label);
        }
        return out;
    }

    int selection() {
        String pref = Sp.get(PREF, "");
        if (TextUtils.isEmpty(pref)) return 0;
        if (AUTO.equals(pref)) return 1;
        for (int i = 0; i < tracks.size(); i++) {
            if (pref.equals(tracks.get(i).lan)) return i + 2;
        }
        return 0;
    }

    void setSelection(int index) {
        if (index <= 0) {
            Sp.put(PREF, "");
            if (cueJob != null) {
                cueJob.cancel();
                cueJob = null;
            }
            loadedLan = "";
            clearCues();
            return;
        }
        if (index == 1) {
            Sp.put(PREF, AUTO);
            applyPreference();
            return;
        }
        int ti = index - 2;
        if (ti < 0 || ti >= tracks.size()) return;
        BiliApi.SubtitleTrack t = tracks.get(ti);
        Sp.put(PREF, t.lan);
        loadCues(t);
    }

    private void applyPreference() {
        if (dead()) return;
        String pref = Sp.get(PREF, "");
        if (TextUtils.isEmpty(pref)) {
            clearCues();
            return;
        }
        BiliApi.SubtitleTrack target = null;
        if (AUTO.equals(pref)) {
            target = pickAuto();
        } else {
            for (BiliApi.SubtitleTrack t : tracks) {
                if (pref.equals(t.lan)) {
                    target = t;
                    break;
                }
            }
        }
        if (target == null) {
            clearCues();
            return;
        }
        loadCues(target);
    }

    /** 自动模式优先人工中文轨，其次 AI 中文字幕，最后任意一条。 */
    private BiliApi.SubtitleTrack pickAuto() {
        BiliApi.SubtitleTrack best = null;
        int bestScore = -1;
        for (BiliApi.SubtitleTrack t : tracks) {
            String lan = t.lan == null ? "" : t.lan.toLowerCase();
            int score;
            if ("zh-cn".equals(lan) || "zh-hans".equals(lan)) score = 5;
            else if (lan.startsWith("zh")) score = 4;
            else if (lan.startsWith("ai-zh")) score = 3;
            else if (lan.contains("zh")) score = 2;
            else score = 1;
            if (score > bestScore) {
                bestScore = score;
                best = t;
            }
        }
        return best;
    }

    private void loadCues(final BiliApi.SubtitleTrack track) {
        if (track == null || TextUtils.isEmpty(track.url)) {
            clearCues();
            return;
        }
        final String key = loadedKey;
        if (track.lan.equals(loadedLan) && cues.size() > 0) return;
        if (cueJob != null) cueJob.cancel();
        loadedLan = track.lan;
        clearCues();
        cueJob = Async.go(activity, new Async.Task<List<BiliApi.SubtitleCue>>() {
            @Override
            public List<BiliApi.SubtitleCue> run() throws Exception {
                return BiliApi.subtitleCues(track.url);
            }
        }, new Async.Callback<List<BiliApi.SubtitleCue>>() {
            @Override
            public void onSuccess(List<BiliApi.SubtitleCue> list) {
                if (dead() || !key.equals(loadedKey) || !track.lan.equals(loadedLan)) return;
                cues.clear();
                if (list != null) cues.addAll(list);
                cueStarts = new long[cues.size()];
                cueEnds = new long[cues.size()];
                for (int i = 0; i < cues.size(); i++) {
                    cueStarts[i] = cues.get(i).startMs;
                    cueEnds[i] = cues.get(i).endMs;
                }
                com.dsfish.bilitv.AppLog.i("BiliTV", "subtitle loaded lang=" + track.lan
                        + " n=" + cues.size());
                setShown("");
            }

            @Override
            public void onError(Exception e) {
                com.dsfish.bilitv.AppLog.i("BiliTV", "subtitle load failed: " + e.getMessage());
            }
        });
    }

    /** 每帧调用：posMs 为当前播放位置（毫秒）。 */
    void update(long posMs) {
        if (view == null || cues.isEmpty()) return;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        int idx = SubtitleTimeline.find(posMs, cueStarts, cueEnds);
        setShown(idx >= 0 ? cues.get(idx).text : "");
    }

    private void setShown(String text) {
        if (view == null) return;
        String safe = text == null ? "" : text;
        if (safe.equals(shownText) && view.getVisibility() == (safe.isEmpty() ? View.GONE : View.VISIBLE)) {
            return;
        }
        shownText = safe;
        if (safe.isEmpty()) {
            view.setVisibility(View.GONE);
        } else {
            view.setText(safe);
            view.setVisibility(View.VISIBLE);
        }
    }

    private void clearCues() {
        cues.clear();
        cueStarts = new long[0];
        cueEnds = new long[0];
        setShown("");
    }

    private void clearAll() {
        listJobCancel();
        cancelJobs();
        loadedKey = "";
        loadedLan = "";
        tracks.clear();
        clearCues();
    }

    private void listJobCancel() {
        if (listJob != null) {
            listJob.cancel();
            listJob = null;
        }
    }

    private void cancelJobs() {
        listJobCancel();
        if (cueJob != null) {
            cueJob.cancel();
            cueJob = null;
        }
    }

    private boolean dead() {
        return activity.isFinishing() || activity.isDestroyed();
    }

    void destroy() {
        cancelJobs();
        if (view != null) {
            view.setText("");
            view.setVisibility(View.GONE);
        }
    }
}
