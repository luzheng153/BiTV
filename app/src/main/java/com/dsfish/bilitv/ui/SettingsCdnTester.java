package com.dsfish.bilitv.ui;

import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.AppLog;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.api.Http;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.CdnSettings;

/**
 * 设置面板里的 CDN 线路测速：逐条串行下载小片段，结果写回 OptionPanel.Group。
 * 独立管理任务与代际，面板关闭/页面销毁时能立刻中断并作废旧线程。
 */
final class SettingsCdnTester {

    interface Host {
        boolean isUiAlive();
    }

    /** 每条线路最多下这么多字节 / 最多测这么久（照 PiliPlus 的 8MB/15s 砍半，省流量） */
    private static final long SPEED_MAX_BYTES = 3L * 1024 * 1024;
    private static final long SPEED_MAX_MS = 6000;

    private final AppCompatActivity activity;
    private final Host host;

    /** 每次打开测速面板自增，用来把旧的测速线程作废（面板关了再开不会串台） */
    private int speedTestSeq;
    private Async.Job speedTestJob;
    private volatile boolean speedTestRunning;

    SettingsCdnTester(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    void cancel() {
        speedTestSeq++;
        speedTestRunning = false;
        if (speedTestJob != null) {
            speedTestJob.cancel();
            speedTestJob = null;
        }
    }

    /**
     * 由面板里的「开始测速」按钮触发，结果直接显示在下面每条线路右侧。
     *
     * 逐条串行测，不并发 —— 并发会互相抢带宽，12 条一起跑出来的数字没意义。
     * 放独立线程跑：既不像占 4 线程池那样挤占列表/取流，也不像 Async.fire 单线程队列那样
     * 把播放进度上报堵在 70 多秒的测速后面；面板关掉（onDismiss 里 cancel）就停。
     */
    void start(final OptionPanel panel, final OptionPanel.Group gCdn) {
        if (speedTestRunning) {
            Toast.makeText(activity, "测速进行中，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        cancel();
        speedTestRunning = true;
        final int seq = speedTestSeq;
        gCdn.setAllSubs("测速中…");
        panel.refresh();
        speedTestJob = Async.detached(new Async.Task<Void>() {
            @Override
            public Void run() {
                try {
                    if (seq != speedTestSeq) return null;
                    String sample;
                    try {
                        sample = BiliApi.cdnSpeedSample();
                    } catch (Exception e) {
                        AppLog.w("BiliTV", "cdn speed sample failed: " + e.getMessage());
                        final String msg = "测速失败";
                        activity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!host.isUiAlive()) return;
                                if (seq != speedTestSeq) return;
                                gCdn.setAllSubs(msg);
                                panel.refresh();
                            }
                        });
                        return null;
                    }
                    for (int i = 0; i < CdnSettings.NAMES.length; i++) {
                        if (seq != speedTestSeq) return null;
                        String url = BiliApi.speedTestUrl(sample, CdnSettings.HOSTS[i]);
                        String text = url == null
                                ? "不可用"
                                : Http.speedTest(url, BiliApi.REF_WWW, SPEED_MAX_BYTES, SPEED_MAX_MS);
                        final int idx = i;
                        final String res = text;
                        activity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!host.isUiAlive()) return;
                                if (seq != speedTestSeq) return;
                                gCdn.setSub(idx, res);
                                panel.refresh();
                            }
                        });
                    }
                    return null;
                } finally {
                    if (seq == speedTestSeq) speedTestRunning = false;
                }
            }
        });
    }
}