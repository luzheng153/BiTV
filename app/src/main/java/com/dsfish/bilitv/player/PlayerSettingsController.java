package com.dsfish.bilitv.player;

import android.content.Context;
import android.content.DialogInterface;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;

import androidx.appcompat.app.AlertDialog;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.ui.OptionPanel;
import com.dsfish.bilitv.util.AspectSettings;
import com.dsfish.bilitv.util.DmSettings;
import com.dsfish.bilitv.util.PlaybackSpeed;

import java.util.ArrayList;
import java.util.List;

/**
 * 播放页设置面板：清晰度 + 解码方式 + 画面比例 + 弹幕。
 *
 * 负责构建菜单键设置弹窗、收集选项并应用；重新取流 / 停止旧流 / 保存偏好通过 Host 回到 Activity。
 */
final class PlayerSettingsController {

    interface Host {
        boolean isLive();

        int getCodecPref();

        void setCodecPref(int codec);

        List<Integer> getVideoQns();

        int getQnIndex();

        void setQnIndex(int index);

        boolean hasSessionAudioOverride();

        void clearSessionAudioOverride();

        void applyAspect();

        void applyDanmakuSettings();

        void applyPlaybackSpeed(int index);

        List<String> getSubtitleLabels();

        int getSubtitleSelection();

        void setSubtitleSelection(int index);

        void showHud(String text);

        boolean hasPlayer();

        boolean isPrepared();

        long getCurrentPositionMs();

        void setPendingSeekMs(long ms);

        void clearLiveReloadState();

        void stopForReload();

        void load();
    }

    private final Context context;
    private final Host host;

    PlayerSettingsController(Context context, Host host) {
        this.context = context;
        this.host = host;
    }

    /**
     * 菜单键弹出的设置面板：清晰度 + 解码方式 + 弹幕（开关 / 字号 / 透明度 / 同屏上限）。
     * 遥控器上下键移动、确定键选中，点「确定」才生效；弹幕设置立即生效，
     * 清晰度或解码方式变了才重新加载。
     */
    void showDialog() {
        final boolean isLive = host.isLive();

        // ---------- 清晰度候选 ----------
        final List<Integer> qns = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        if (isLive) {
            for (int i = 0; i < PlayerQuality.LIVE_QNS.length; i++) {
                qns.add(PlayerQuality.LIVE_QNS[i]);
                labels.add(PlayerQuality.LIVE_QN_NAMES[i]);
            }
        } else {
            for (Integer q : host.getVideoQns()) {
                if (q != null) {
                    qns.add(q);
                    labels.add(BiliApi.qnName(q));
                }
            }
            if (qns.isEmpty()) {
                qns.add(PlayerQuality.DEFAULT_VIDEO_QN);
                labels.add(BiliApi.qnName(PlayerQuality.DEFAULT_VIDEO_QN));
            }
        }
        final int qnSel = Math.max(0, Math.min(host.getQnIndex(), qns.size() - 1));

        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gQn = panel.addGroup("清晰度",
                labels.toArray(new String[0]), qnSel);
        // 面板里显示的是用户偏好（codecPref），不是会话内的临时降级——
        // 用户看到自己选的是 HEVC，就不会以为设置被改了
        final OptionPanel.Group gCodec = panel.addGroup("解码方式",
                new String[]{"HEVC / H.265（硬解）", "AVC / H.264（硬解）"},
                host.getCodecPref() == 12 ? 0 : 1);
        panel.addNote("选哪种编码就只用哪种；该编码没有可用轨道/流时才会自动换另一种。");
        final OptionPanel.Group gAspect = panel.addGroup("画面比例",
                AspectSettings.NAMES, AspectSettings.index());
        panel.addNote("自适应完整显示留黑边；裁剪铺满保持比例但会切掉边缘。");

        final OptionPanel.Group gSpeed;
        final OptionPanel.Group gSub;
        if (!isLive) {
            gSpeed = panel.addGroup("播放速度",
                    PlaybackSpeed.NAMES, PlaybackSpeed.index());
            List<String> subLabels = host.getSubtitleLabels();
            if (subLabels == null || subLabels.isEmpty()) subLabels = new ArrayList<>();
            gSub = panel.addGroup("字幕",
                    subLabels.toArray(new String[0]), host.getSubtitleSelection());
            panel.addNote("倍速立即生效；字幕来自 B 站 CC / AI 字幕，未登录或视频没有字幕时列表可能只有「关闭 / 自动」。");
        } else {
            gSpeed = null;
            gSub = null;
        }

        final OptionPanel.Group gDmOn = panel.addGroup("弹幕", DmSettings.ON_NAMES, DmSettings.onIndex());
        final OptionPanel.Group gDmSize = panel.addGroup("弹幕字号", DmSettings.SIZE_NAMES, DmSettings.sizeIndex());
        final OptionPanel.Group gDmAlpha = panel.addGroup("弹幕透明度", DmSettings.ALPHA_NAMES, DmSettings.alphaIndex());
        final OptionPanel.Group gDmMax = panel.addGroup("同屏弹幕上限", DmSettings.MAX_NAMES, DmSettings.maxIndex());
        panel.addNote(isLive
                ? "直播弹幕走实时长连接，直播重载或网络切换后会自动重连。"
                : "同屏达到上限后，新弹幕直接丢弃，不会排队。");

        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle("播放设置")
                .setView(panel.view())
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        applySettings(qns.get(gQn.selected()),
                                gCodec.selected() == 0 ? 12 : 7,
                                gAspect.selected(),
                                gSpeed == null ? -1 : gSpeed.selected(),
                                gSub == null ? -1 : gSub.selected(),
                                gDmOn.selected(), gDmSize.selected(),
                                gDmAlpha.selected(), gDmMax.selected());
                    }
                })
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                // 背景和播放列表用同一份半透明底色（FF6699 粉 + 半透明白描边）
                if (dialog.getWindow() != null) {
                    dialog.getWindow().setBackgroundDrawableResource(
                            R.drawable.bg_playlist_panel);
                }
                // 底部「取消 / 确定」：AlertDialog 这两个按钮在盒子（类 TV 输入）上拿不到焦点，
                // 遥控器下键走到最后一排就顶死，只能鼠标点。这里手动放开焦点并接一条上下通道。
                final Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
                final Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
                for (Button b : new Button[]{pos, neg}) {
                    if (b == null) continue;
                    b.setFocusable(true);
                    b.setFocusableInTouchMode(true);
                }
                panel.setTailNextDownId(android.R.id.button1);
                dialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
                    @Override
                    public boolean onKey(DialogInterface d, int keyCode, KeyEvent e) {
                        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                        View focus = dialog.getCurrentFocus();
                        if (keyCode == KeyEvent.KEYCODE_DPAD_UP
                                && (focus == pos || focus == neg)) {
                            panel.requestLastFocus();
                            return true;
                        }
                        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && pos != null) {
                            // 焦点已经在面板最后一排、下面没有可聚焦项：直接交给「确定」
                            View next = focus == null
                                    ? null : focus.focusSearch(View.FOCUS_DOWN);
                            if (next == null || next == focus) {
                                pos.requestFocus();
                                return true;
                            }
                        }
                        return false;
                    }
                });
                panel.requestFirstFocus();
            }
        });
        // 播放 / 直播界面零动画：不设窗口动画（默认 AppCompat 弹窗会带缩放淡入淡出）
        if (dialog.getWindow() != null) {
            WindowManager.LayoutParams dlp = dialog.getWindow().getAttributes();
            dlp.windowAnimations = 0;
            dialog.getWindow().setAttributes(dlp);
        }
        dialog.show();
    }

    /** 设置面板点「确定」后生效 */
    private void applySettings(int qn, int codec, int aspect,
                               int speedIdx, int subSel,
                               int dmOn, int dmSize, int dmAlpha, int dmMax) {
        final boolean isLive = host.isLive();
        boolean needReload = false;

        // 画面比例：立即生效，不用重新加载
        if (aspect != AspectSettings.index()) {
            AspectSettings.save(aspect);
            host.applyAspect();
        }

        // 倍速 / 字幕：立即生效，不用重新加载
        boolean speedChanged = false;
        if (!isLive && speedIdx >= 0 && speedIdx != PlaybackSpeed.index()) {
            PlaybackSpeed.save(speedIdx);
            host.applyPlaybackSpeed(speedIdx);
            speedChanged = true;
        }
        boolean subChanged = false;
        if (!isLive && subSel >= 0 && subSel != host.getSubtitleSelection()) {
            host.setSubtitleSelection(subSel);
            subChanged = true;
        }

        // 弹幕设置：立即生效，不用重新加载
        DmSettings.save(dmOn, dmSize, dmAlpha, dmMax);
        host.applyDanmakuSettings();

        if (codec != host.getCodecPref()) {
            host.setCodecPref(codec);
            needReload = true;
        }
        // 用户手动点了「确定」（哪怕没换编码）就重来：会话内的临时降级（直播 HEVC→AVC、
        // 杜比起不来改 AAC）都作废，按当前编码/杜比设置重新取流
        if (host.hasSessionAudioOverride()) {
            host.clearSessionAudioOverride();
            needReload = true;
        }

        int newIndex;
        if (isLive) {
            newIndex = 0;
            for (int i = 0; i < PlayerQuality.LIVE_QNS.length; i++) {
                if (PlayerQuality.LIVE_QNS[i] == qn) newIndex = i;
            }
        } else {
            newIndex = host.getVideoQns().indexOf(qn);
            if (newIndex < 0) newIndex = 0;
        }
        if (newIndex != host.getQnIndex()) {
            host.setQnIndex(newIndex);
            needReload = true;
        }

        if (needReload) {
            host.clearLiveReloadState();
            String qnName = isLive
                    ? PlayerQuality.LIVE_QN_NAMES[host.getQnIndex()]
                    : BiliApi.qnName(qn);
            host.showHud("已应用：" + qnName + (codec == 12 ? " · HEVC" : " · AVC")
                    + (speedChanged ? " · 倍速 " + PlaybackSpeed.summary() : "")
                    + (subChanged ? " · 字幕已切换" : "")
                    + " · " + DmSettings.summary());
            if (host.hasPlayer()) {
                // 直播也要先停：旧 HEVC 解码器还没释放就建新的，盒子上直接
                // 报 0xfffffff4（资源不足）。点播顺便记进度，回来跳回去
                long pos = (!isLive && host.isPrepared()) ? host.getCurrentPositionMs() : 0;
                if (!isLive && pos > 2_000) host.setPendingSeekMs(pos);   // 记下进度，新流起播后跳回去
                host.stopForReload();
            }
            host.load();
        } else {
            if (speedChanged || subChanged) {
                host.showHud((speedChanged ? "倍速 " + PlaybackSpeed.summary() : "")
                        + (speedChanged && subChanged ? " · " : "")
                        + (subChanged ? "字幕已切换" : ""));
            } else {
                host.showHud(DmSettings.summary());
            }
        }
    }
}