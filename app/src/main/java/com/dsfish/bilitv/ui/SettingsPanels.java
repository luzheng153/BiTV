package com.dsfish.bilitv.ui;

import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.CacheCleaner;
import com.dsfish.bilitv.util.CdnSettings;
import com.dsfish.bilitv.util.Diag;
import com.dsfish.bilitv.util.DmSettings;
import com.dsfish.bilitv.util.PlaySettings;
import com.dsfish.bilitv.util.PlaybackStats;
import com.dsfish.bilitv.util.RecommendSettings;
import com.dsfish.bilitv.util.Sp;

/**
 * 首页设置各二级面板的内容构建与保存逻辑：
 * 播放（解码 / CDN / 连播 / 1080P）、杜比、弹幕、推荐源、界面、缓存 / 诊断。
 * 弹窗的显示、返回与焦点恢复由 SettingsDialogController 统一负责。
 */
final class SettingsPanels {

    interface Host {
        int getPrefCodec();

        boolean isUiAlive();

        void onRecommendSourceChanged();

        void onFavTabVisibilityChanged();
    }

    static final class PanelSpec {
        final String title;
        final OptionPanel panel;
        final Runnable onOk;

        PanelSpec(String title, OptionPanel panel, Runnable onOk) {
            this.title = title;
            this.panel = panel;
            this.onOk = onOk;
        }
    }

    private final AppCompatActivity activity;
    private final Host host;
    private final SettingsCdnTester cdnTester;
    private Async.Job cleanJob;

    SettingsPanels(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        this.cdnTester = new SettingsCdnTester(activity, new SettingsCdnTester.Host() {
            @Override
            public boolean isUiAlive() {
                return SettingsPanels.this.host.isUiAlive();
            }
        });
    }

    /** 二级：播放相关 */
    PanelSpec play() {
        final OptionPanel panel = new OptionPanel(activity);
        final int oldCdn = CdnSettings.index();
        final OptionPanel.Group gCodec = panel.addGroup("默认解码方式",
                new String[]{"HEVC / H.265 优先", "AVC / H.264 优先（默认）"},
                host.getPrefCodec() == 7 ? 1 : 0);
        panel.addNote("选哪种编码就只用哪种；该编码没有可用轨道/流时才会自动换另一种。");
        // CDN 测速改成按钮：焦点落在这一行、按 OK 才开始测（以前是「开启 / 关闭」开关，
        // 而且一进面板就自动跑满 12 条线路、约 30MB 流量，拦不住）。结果仍然长在下面每条线路右侧。
        final OptionPanel.Group[] gCdnRef = new OptionPanel.Group[1];
        panel.addAction("开始测速（每条线路下 3MB，共约 30MB 流量）",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        OptionPanel.Group g = gCdnRef[0];
                        if (g == null) return;
                        cdnTester.start(panel, g);
                    }
                });
        final OptionPanel.Group gCdn = panel.addGroup("CDN 线路", CdnSettings.NAMES,
                CdnSettings.index(), new String[CdnSettings.NAMES.length]);
        gCdnRef[0] = gCdn;
        panel.addNote("右侧是模拟下载速度（每条线路下 3MB 片段算，最多等 6 秒）；"
                + "看着快不等于一定能播，个别线路会 403。改完按确定，下次播放才生效。");
        final OptionPanel.Group gAutoNext = panel.addGroup("播放列表自动播放",
                PlaySettings.AUTO_NEXT_NAMES, PlaySettings.autoNextIndex());
        panel.addNote("播完会弹出「接下来播放」并倒计时，这段时间按返回键可取消；分P 视频按 P 顺序走。选择 0 秒时播完立即切换。");
        // 免登录 1080P（照 PiliPlus 的 p1080 / try_look=1）：未登录默认关、可手动开；
        // 已登录账号固定关闭、禁止开启（整组只留一行，避免误选）。
        final boolean loggedIn = Sp.isLogin();
        final OptionPanel.Group gP1080;
        if (loggedIn) {
            gP1080 = panel.addGroup("免登录查看1080P视频",
                    new String[]{"关闭（已登录账号，禁止开启）"}, 0);
        } else {
            gP1080 = panel.addGroup("免登录查看1080P视频",
                    new String[]{"开启", "关闭（默认）"},
                    PlaySettings.p1080Pref() ? 0 : 1);
        }
        panel.addNote(loggedIn
                ? "已登录账号：清晰度按账号权限来，此项固定关闭、不可开启。"
                : "仅未登录时可选：开启后取流会附带 try_look=1 向 B 站申请 1080P 试看档，"
                + "能否拿到 1080P 以服务端实际返回为准；默认关闭，下次播放生效。");

        return new PanelSpec("播放", panel, new Runnable() {
            @Override
            public void run() {
                boolean avc = gCodec.selected() == 1;
                Sp.put("codec_pref", avc ? "7" : "12");
                int newCdn = gCdn.selected();
                CdnSettings.save(newCdn);
                if (newCdn != oldCdn) {
                    // 切换 CDN 线路：清掉 CDN 优选结果与已解析的预取地址，下次取流重新探测
                    BiliApi.clearCdnCaches();
                    com.dsfish.bilitv.player.PlayerActivity.clearPrefetchCache();
                }
                int autoNextSec = PlaySettings.AUTO_NEXT_SECONDS[gAutoNext.selected()];
                PlaySettings.setAutoNextSec(autoNextSec);
                boolean p1080 = !Sp.isLogin() && gP1080.selected() == 0;
                PlaySettings.setP1080(p1080);
                Toast.makeText(activity,
                        (avc ? "AVC 优先" : "HEVC 优先") + " · " + CdnSettings.summary()
                                + " · 自动连播" + (autoNextSec < 0 ? "关" : "开（" + autoNextSec + "秒）")
                                + " · 免登录1080P" + (p1080 ? "开" : "关"),
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 二级：杜比音效开关（首页设置里直接可改，播放器菜单不再放这一项） */
    PanelSpec dolby() {
        final OptionPanel panel = new OptionPanel(activity);
        final OptionPanel.Group gDolby = panel.addGroup("杜比音效（E-AC-3）",
                new String[]{"开启（有杜比轨就用，音质更好）", "关闭（默认，只用 AAC）"},
                Sp.getBool("dolby_on", false) ? 0 : 1);
        panel.addNote("盒子有 AML 杜比硬解（AML.google.ec3.decoder），起不来会自动退回 AAC；"
                + "Hi-Res 无损是 FLAC，本机没有解码器，暂不支持。");
        return new PanelSpec("杜比音效", panel, new Runnable() {
            @Override
            public void run() {
                Sp.putBool("dolby_on", gDolby.selected() == 0);
                Toast.makeText(activity,
                        "杜比音效已" + (gDolby.selected() == 0 ? "开启" : "关闭"),
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 二级：弹幕 */
    PanelSpec danmaku() {
        final OptionPanel panel = new OptionPanel(activity);
        final OptionPanel.Group gDmOn = panel.addGroup("弹幕", DmSettings.ON_NAMES, DmSettings.onIndex());
        final OptionPanel.Group gDmSize = panel.addGroup("弹幕字号", DmSettings.SIZE_NAMES, DmSettings.sizeIndex());
        final OptionPanel.Group gDmAlpha = panel.addGroup("弹幕透明度", DmSettings.ALPHA_NAMES, DmSettings.alphaIndex());
        final OptionPanel.Group gDmMax = panel.addGroup("同屏弹幕上限", DmSettings.MAX_NAMES, DmSettings.maxIndex());
        panel.addNote("同屏达到上限后，新弹幕直接丢弃，不会排队。视频/番剧用弹幕列表，直播用实时长连接。");

        return new PanelSpec("弹幕", panel, new Runnable() {
            @Override
            public void run() {
                DmSettings.save(gDmOn.selected(), gDmSize.selected(),
                        gDmAlpha.selected(), gDmMax.selected());
                Toast.makeText(activity, DmSettings.summary(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 二级：首页推荐源 */
    PanelSpec recommend() {
        final OptionPanel panel = new OptionPanel(activity);
        final OptionPanel.Group gRcmd = panel.addGroup("首页推荐来源",
                RecommendSettings.NAMES, RecommendSettings.index());
        panel.addNote("默认 App 端；Web 端、桌面端走网页推荐接口。切换后自动刷新推荐。");

        return new PanelSpec("首页推荐源", panel, new Runnable() {
            @Override
            public void run() {
                boolean changed = gRcmd.selected() != RecommendSettings.index();
                RecommendSettings.save(gRcmd.selected());
                Toast.makeText(activity,
                        RecommendSettings.summary(), Toast.LENGTH_SHORT).show();
                if (changed) host.onRecommendSourceChanged();
            }
        });
    }

    /** 二级：界面（目前只有「收藏 Tab 显示 / 隐藏」） */
    PanelSpec ui() {
        final OptionPanel panel = new OptionPanel(activity);
        final OptionPanel.Group gFav = panel.addGroup("收藏 Tab",
                new String[]{"显示（默认）", "隐藏（Tab 栏少一格）"},
                Sp.getBool("fav_tab_hidden", false) ? 1 : 0);
        panel.addNote("隐藏只影响 Tab 栏这一格，收藏夹和收藏的视频不会动；嫌 Tab 太多可以关掉，"
                + "随时能在设置里改回来。");

        return new PanelSpec("界面", panel, new Runnable() {
            @Override
            public void run() {
                boolean hidden = gFav.selected() == 1;
                Sp.putBool("fav_tab_hidden", hidden);
                host.onFavTabVisibilityChanged();
                Toast.makeText(activity,
                        hidden ? "已隐藏收藏 Tab" : "已显示收藏 Tab",
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 二级：缓存 / 诊断 / 关于 */
    PanelSpec cache() {
        final OptionPanel panel = new OptionPanel(activity);
        final OptionPanel.Group gCache = panel.addGroup("封面缓存",
                new String[]{"自动管理（Glide 上限 80 MB，自动淘汰）", "现在清理一次"}, 0);
        final OptionPanel.Group gStats = panel.addGroup("播放统计",
                new String[]{"保留（默认）", "清空统计"}, 0);
        panel.addNote("内存缓存上限 20 MB、Bitmap 池 16 MB、磁盘封面 80 MB；缓存只存封面图，清掉不影响登录和偏好。\n\n"
                + Diag.summary(activity) + "\n\n"
                + PlaybackStats.summary() + "\n\n"
                + "小米盒子4 / Android TV 专用，调试签名，仅供自用。");

        return new PanelSpec("缓存 / 诊断", panel, new Runnable() {
            @Override
            public void run() {
                if (gCache.selected() == 1) cleanCacheNow();
                if (gStats.selected() == 1) {
                    PlaybackStats.reset();
                    Toast.makeText(activity, "播放统计已清空", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    /** 设置页「现在清理一次」 */
    private void cleanCacheNow() {
        Toast.makeText(activity, "正在清理缓存…", Toast.LENGTH_SHORT).show();
        if (cleanJob != null) cleanJob.cancel();
        cleanJob = Async.go(activity, new Async.Task<Long>() {
            @Override
            public Long run() throws Exception {
                long before = CacheCleaner.size(activity.getApplicationContext());
                CacheCleaner.clear(activity.getApplicationContext());
                return before;
            }
        }, new Async.Callback<Long>() {
            @Override
            public void onSuccess(Long before) {
                if (!host.isUiAlive()) return;
                long size = before == null ? 0 : before;
                Toast.makeText(activity,
                        size > 0 ? "已清理 " + CacheCleaner.format(size) + " 缓存" : "缓存已经是空的",
                        Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(Exception e) {
                if (!host.isUiAlive()) return;
                Toast.makeText(activity, "清理失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 面板关闭时中断测速 */
    void cancelCdnSpeedTest() {
        cdnTester.cancel();
    }

    /** 页面销毁：中断测速与缓存清理任务 */
    void destroy() {
        cdnTester.cancel();
        if (cleanJob != null) {
            cleanJob.cancel();
            cleanJob = null;
        }
    }
}