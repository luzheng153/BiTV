package com.dsfish.bilitv.player;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.util.Async;

/**
 * 播放取流请求管理：维护加载代际、取消旧请求，并把异步取流结果回调给引擎。
 * 只负责「取流任务」这一层，不处理清晰度状态、播放器或界面。
 */
final class PlaybackSourceLoader {

    interface Listener {
        void onSourceLoaded(int seq, PlaybackSource result);

        void onSourceError(int seq, Exception e);
    }

    private final AppCompatActivity activity;
    private int loadSeq = 0;
    private Async.Job loadJob;

    PlaybackSourceLoader(AppCompatActivity activity) {
        this.activity = activity;
    }

    /** 开始一次新加载：作废旧代际并取消在飞请求，返回本次序号。 */
    int beginLoad() {
        cancelJob();
        return ++loadSeq;
    }

    boolean isCurrent(int seq) {
        return seq == loadSeq;
    }

    int currentSeq() {
        return loadSeq;
    }

    void resolve(final PlaybackSourceResolver.Request req, final int seq, final Listener listener) {
        loadJob = Async.go(activity, new Async.Task<PlaybackSource>() {
            @Override
            public PlaybackSource run() throws Exception {
                return PlaybackSourceResolver.resolve(req);
            }
        }, new Async.Callback<PlaybackSource>() {
            @Override
            public void onSuccess(PlaybackSource data) {
                listener.onSourceLoaded(seq, data);
            }

            @Override
            public void onError(Exception e) {
                listener.onSourceError(seq, e);
            }
        });
    }

    void destroy() {
        cancelJob();
    }

    private void cancelJob() {
        if (loadJob != null) {
            loadJob.cancel();
            loadJob = null;
        }
    }
}