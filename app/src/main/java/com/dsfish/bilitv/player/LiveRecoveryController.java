package com.dsfish.bilitv.player;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.dsfish.bilitv.util.PlaybackStats;

/**
 * 直播断流恢复控制：多源候选（同一次取流返回的各 host）、换源游标、指数退避重试调度。
 * 只维护直播换源/重试状态并通知 Host 重新取流，不直接操作播放器，也不依赖界面控件。
 */
final class LiveRecoveryController {

    interface Host {
        boolean isUiAlive();

        boolean isForeground();

        boolean isLive();

        void showHud(String text);

        void load(boolean resetVodRetry);
    }

    private final Host host;
    private List<String> liveCands = new ArrayList<>();
    private int liveCandIdx = 0;
    private String liveForceUrl = null;
    private final Set<String> liveTried = new HashSet<>();
    private final LiveRetryPolicy policy = new LiveRetryPolicy();
    private boolean retryPending = false;
    private String pendingWhy = "直播中断";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable retryTask = new Runnable() {
        @Override
        public void run() {
            retryPending = false;
            if (!host.isUiAlive() || !host.isForeground() || !host.isLive()) return;
            performRetry();
        }
    };

    LiveRecoveryController(Host host) {
        this.host = host;
    }

    /** 本次 load 请求期望优先使用的直播源（null = 不指定，由取流接口决定）。 */
    String forceUrl() {
        return liveForceUrl;
    }

    /** 取流请求要排除的已失败直播源快照。 */
    Set<String> triedSnapshot() {
        return new HashSet<>(liveTried);
    }

    /** 直播取流成功后记录同一路流的候选源（首项为当前实际选择的源）。 */
    void onCandidates(List<String> urls) {
        liveCands = urls == null ? new ArrayList<String>() : urls;
        liveCandIdx = 0;
    }

    /** 换台 / 清空当前直播源状态。 */
    void clearReloadState() {
        cancel();
        liveForceUrl = null;
        liveCands = new ArrayList<>();
        liveCandIdx = 0;
        policy.reset();
        liveTried.clear();
    }

    /** 网络切换：给直播重连一次全新的机会，并取消尚未执行的旧重试。 */
    void onNetworkChanged(boolean live) {
        policy.reset();
        if (live) {
            liveCandIdx = 0;
            liveForceUrl = null;
            liveTried.clear();
        }
        cancel();
    }

    void resetForNewItem() {
        cancel();
        policy.resetFailures();
    }

    /** 用户主动换档 / 回前台 / 新视频：只清退避计数，保留重连上限。 */
    void resetFailures() {
        cancel();
        policy.resetFailures();
    }

    /** 连续播放稳定 10 秒后重置全部直播重连状态。 */
    void onPlaybackStable() {
        policy.reset();
        liveTried.clear();
    }

    void cancel() {
        retryPending = false;
        handler.removeCallbacks(retryTask);
    }

    /**
     * 直播断流重连：带指数退避（800ms → 1.6s → 3.2s … 最长 8s），避免断流瞬间连续打接口；
     * 到点后先把同一路流的其他 host 试完，都试过才重新向接口取地址；
     * 连续失败超过上限就停，避免节点全挂时无限重试。
     */
    void retry(String why) {
        if (retryPending) return;
        if (!policy.canReload()) {
            host.showHud(why + "，已重连 " + LiveRetryPolicy.MAX_RELOADS + " 次仍未成功");
            return;
        }
        if (!host.isUiAlive() || !host.isForeground()) return;
        retryPending = true;
        pendingWhy = why;
        PlaybackStats.recordStallReason(why);
        long delay = policy.nextDelayMs();
        com.dsfish.bilitv.AppLog.w("BiliTV", "live retry scheduled in " + delay + "ms");
        host.showHud(why + "，正在重连…");
        handler.postDelayed(retryTask, delay);
    }

    /** 退避时间到后真正执行换源 / 重新取流。 */
    private void performRetry() {
        if (liveCands != null && liveCandIdx >= 0 && liveCandIdx < liveCands.size()) {
            liveTried.add(liveCands.get(liveCandIdx));
        }
        int next = -1;
        if (liveCands != null) {
            for (int i = liveCandIdx + 1; i < liveCands.size(); i++) {
                if (!liveTried.contains(liveCands.get(i))) {
                    next = i;
                    break;
                }
            }
        }
        if (next >= 0) {
            liveCandIdx = next;
            liveForceUrl = liveCands.get(next);
            String hostName = Uri.parse(liveForceUrl).getHost();
            com.dsfish.bilitv.AppLog.w("BiliTV", "live switch host " + (liveCandIdx + 1) + "/"
                    + liveCands.size() + " -> " + hostName);
            host.showHud(pendingWhy + "，换源重试（" + (liveCandIdx + 1) + "/" + liveCands.size() + "）");
        } else {
            policy.onReload();
            liveTried.clear();
            liveCands = new ArrayList<>();
            liveCandIdx = 0;
            liveForceUrl = null;
            int retry = policy.reloadCount();
            com.dsfish.bilitv.AppLog.w("BiliTV", "live reload stream, retry=" + retry);
            host.showHud(pendingWhy + "，重新拉流（" + retry + "/" + LiveRetryPolicy.MAX_RELOADS + "）");
        }
        PlaybackStats.recordRetry();
        host.load(false);
    }
}