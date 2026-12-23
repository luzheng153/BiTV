package com.dsfish.bilitv.player;

import android.text.TextUtils;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.PlaybackStats;
import com.dsfish.bilitv.util.Sp;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 播放地址预取器：只解析「下一 P / 下一集 / 相关推荐第一条」的直链并放进
 * {@link PlaybackPrefetchCache}，不创建媒体源、不预载视频流。
 *
 * 从 PlayerPlaybackEngine 拆出，负责预取任务去重、取消与长视频片尾强制刷新。
 */
final class PlaybackPrefetcher {

    interface Prefs {
        int codecPref();
    }

    private static final int DEFAULT_VIDEO_QN = PlayerQuality.DEFAULT_VIDEO_QN;

    private final AppCompatActivity activity;
    private final Prefs prefs;
    private final Object lock = new Object();
    private final Set<String> inFlight = new HashSet<>();
    private final Set<Async.Job> jobs = new HashSet<>();
    /** 防止同一集重复请求 season；force=true（临近片尾）时允许刷新 */
    private long pgcPrefetchFromEp = 0;

    PlaybackPrefetcher(AppCompatActivity activity, Prefs prefs) {
        this.activity = activity;
        this.prefs = prefs;
    }

    private PlaybackSourceResolver.Request buildRequest(
            boolean pgc, String bvid, long cid, long epId) {
        return new PlaybackSourceResolver.Request(
                false, pgc, bvid == null ? "" : bvid, 0, epId, cid,
                DEFAULT_VIDEO_QN, prefs.codecPref(), Sp.getBool("dolby_on", false), null, null);
    }

    /** 预解析下一 P / 下一条视频；force=true 时绕过已有缓存重新解析（长视频地址可能过期）。 */
    void prefetchVideo(String bvid, long cid, boolean force) {
        if (TextUtils.isEmpty(bvid)) return;
        prefetchRequest(buildRequest(false, bvid, cid, 0), force);
    }

    /** 番剧：先找当前集的下一集 ep_id，再预解析下一集地址。 */
    void prefetchPgcNext(final long seasonId, final long currentEpId, boolean force) {
        if (currentEpId <= 0) return;
        synchronized (lock) {
            if (!force && pgcPrefetchFromEp == currentEpId) return;
            pgcPrefetchFromEp = currentEpId;
        }
        final long marker = currentEpId;
        final Async.Job[] holder = new Async.Job[1];
        holder[0] = Async.go(new Async.Task<BiliApi.Ep>() {
            @Override
            public BiliApi.Ep run() throws Exception {
                BiliApi.Season season = seasonId > 0
                        ? BiliApi.pgcSeason(seasonId) : BiliApi.pgcSeasonByEp(currentEpId);
                if (season == null || season.episodes == null) return null;
                for (int i = 0; i < season.episodes.size() - 1; i++) {
                    BiliApi.Ep ep = season.episodes.get(i);
                    if (ep != null && ep.epId == currentEpId) return season.episodes.get(i + 1);
                }
                return null;
            }
        }, new Async.Callback<BiliApi.Ep>() {
            @Override
            public void onSuccess(BiliApi.Ep next) {
                untrack(holder[0]);
                if (next != null && next.epId > 0) {
                    prefetchRequest(buildRequest(true, "", 0, next.epId), force);
                }
            }

            @Override
            public void onError(Exception e) {
                untrack(holder[0]);
                synchronized (lock) {
                    if (!holder[0].isCancelled() && pgcPrefetchFromEp == marker) {
                        pgcPrefetchFromEp = 0;
                    }
                }
            }
        });
        track(holder[0]);
    }

    private void prefetchRequest(final PlaybackSourceResolver.Request req, final boolean force) {
        if (req == null || req.live) return;
        final String key = PlaybackSourceResolver.cacheKey(req);
        if (TextUtils.isEmpty(key)) return;
        if (!force && PlaybackPrefetchCache.contains(key)) return;
        synchronized (lock) {
            if (!inFlight.add(key)) return;
        }
        final Async.Job[] holder = new Async.Job[1];
        holder[0] = Async.go(new Async.Task<PlaybackSource>() {
            @Override
            public PlaybackSource run() throws Exception {
                return PlaybackSourceResolver.resolve(req);
            }
        }, new Async.Callback<PlaybackSource>() {
            @Override
            public void onSuccess(PlaybackSource result) {
                untrack(holder[0]);
                synchronized (lock) {
                    inFlight.remove(key);
                }
                if (result == null
                        || (TextUtils.isEmpty(result.url) && TextUtils.isEmpty(result.vUrl))) {
                    PlaybackStats.recordPrefetchFail();
                    return;
                }
                PlaybackPrefetchCache.put(key, result);
                PlaybackStats.recordPrefetchDone();
                com.dsfish.bilitv.AppLog.i("BiliTV", "prefetched "
                        + (req.pgc ? "ep=" + req.epId : "bvid=" + req.bvid + " cid=" + req.cid)
                        + " qn=" + result.qn + " codec=" + result.codec
                        + (force ? " (refresh)" : ""));
            }

            @Override
            public void onError(Exception e) {
                untrack(holder[0]);
                synchronized (lock) {
                    inFlight.remove(key);
                }
                if (e instanceof PlaybackSourceResolver.UpowerExclusiveException) {
                    com.dsfish.bilitv.AppLog.i("BiliTV", "prefetch skipped upower exclusive");
                    return;
                }
                if (!holder[0].isCancelled()) PlaybackStats.recordPrefetchFail();
                com.dsfish.bilitv.AppLog.i("BiliTV", "prefetch failed (ignored): " + e.getMessage());
            }
        });
        track(holder[0]);
    }

    private void track(Async.Job job) {
        if (job == null) return;
        synchronized (lock) {
            jobs.add(job);
        }
    }

    private void untrack(Async.Job job) {
        if (job == null) return;
        synchronized (lock) {
            jobs.remove(job);
        }
    }

    /** 取消所有预取任务并清空内存状态（页面销毁或网络切换时调用）。 */
    void cancelPending() {
        List<Async.Job> copy;
        synchronized (lock) {
            copy = new ArrayList<>(jobs);
            jobs.clear();
            inFlight.clear();
            pgcPrefetchFromEp = 0;
        }
        for (Async.Job job : copy) {
            if (job != null) job.cancel();
        }
    }

    void destroy() {
        cancelPending();
    }
}
