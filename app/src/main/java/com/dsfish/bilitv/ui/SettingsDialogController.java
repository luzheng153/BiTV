package com.dsfish.bilitv.ui;

import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.dsfish.bilitv.BuildConfig;
import com.dsfish.bilitv.R;

/**
 * 首页设置与账号弹窗协调器：一级设置菜单、二级面板弹窗的显示/返回/焦点恢复。
 * 各二级面板内容与偏好保存见 SettingsPanels，CDN 测速见 SettingsCdnTester，
 * 账号菜单与退出登录见 AccountMenuController。
 */
final class SettingsDialogController {

    interface Host {
        boolean isUiAlive();

        int getPrefCodec();

        void openCodecSettings();

        void onRecommendSourceChanged();

        void onFavTabVisibilityChanged();

        void onLoggedOut();
    }

    /** 二级面板只有一个：防止极端情况（连点两下 / 焦点错乱）叠出两层同款面板 */
    private AlertDialog panelDialog;
    /** 一级设置菜单上次停在的项：从二级面板退回时焦点回到它，而不是永远跳回第一项 */
    private int settingsMenuIndex = -1;
    /**
     * 一级设置菜单的唯一实例。
     * 二级面板退回时**必须复用**这一个，不能每次 showCodecSettings() 新开一个 ——
     * 旧窗口没关、新窗口又压上来，点几次设置就叠几层，返回键一次只关得掉一层（2.5.1 修）。
     */
    private AlertDialog settingsDialog;
    /** 一级菜单的行，复用弹窗时用来把焦点摆回原来那一项 */
    private TextView[] settingsRows;
    /** 每次 settingsFocusRow 递增：延迟重试只认最后一次请求，旧的作废 */
    private int settingsFocusToken;

    private final androidx.appcompat.app.AppCompatActivity activity;
    private final Host host;
    private final SettingsPanels panels;
    private final AccountMenuController accountMenu;

    SettingsDialogController(androidx.appcompat.app.AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        this.panels = new SettingsPanels(activity, new SettingsPanels.Host() {
            @Override
            public int getPrefCodec() {
                return SettingsDialogController.this.host.getPrefCodec();
            }

            @Override
            public boolean isUiAlive() {
                return SettingsDialogController.this.host.isUiAlive();
            }

            @Override
            public void onRecommendSourceChanged() {
                SettingsDialogController.this.host.onRecommendSourceChanged();
            }

            @Override
            public void onFavTabVisibilityChanged() {
                SettingsDialogController.this.host.onFavTabVisibilityChanged();
            }
        });
        this.accountMenu = new AccountMenuController(activity, new AccountMenuController.Host() {
            @Override
            public void onLoggedOut() {
                SettingsDialogController.this.host.onLoggedOut();
            }
        });
    }

    /**
     * 主页「设置」：先选分类，再进二级面板。
     * 全部分类都存 Sp，播放器打开时读取；播放中按菜单键改的是同一份数据。
     *
     * 一级菜单用 OptionPanel 的行（不是 AlertDialog.setItems 的 ListView）：
     * 盒子上的 ListView 拿不到「行」焦点，从二级面板退回来也恢复不到原来那一项。
     */
    void showCodecSettings() {
        // 已经在显示：二级面板退回来（确定 / 取消 / 返回）都走这里，只把焦点摆回原来那一项，
        // 绝不再 new 一个弹窗 —— 以前每退一次就多开一层同款菜单，越点叠得越多。
        if (settingsDialog != null && settingsDialog.isShowing()) {
            // 弹窗已经在显示、视图早量过了，定位一次就够。这里不挂延迟重试：
            // 用户按返回退回一级菜单后立刻按下键时，延迟那几拍会把焦点抢回原来那项。
            if (settingsRows != null && settingsRows.length > 0) {
                int i = settingsMenuIndex < 0 ? 0 : settingsMenuIndex;
                if (i >= settingsRows.length) i = 0;
                settingsFocusToken++;              // 作废可能还挂着的旧重试
                settingsRows[i].requestFocus();
            }
            return;
        }
        // 先把「要落到哪一项」定下来 —— 弹窗 show 的瞬间框架会把焦点给第一行，
        // 那一行会把自己的下标写进 settingsMenuIndex，晚了就读不到原来那项了。
        final int wantIdx = settingsMenuIndex < 0 ? 0 : settingsMenuIndex;
        final String[] items = {"播放（解码 / CDN / 连播 / 1080P）", "杜比音效", "弹幕", "首页推荐源",
                "界面（收藏 Tab 显示 / 隐藏）", "缓存 / 诊断 / 关于"};
        final OptionPanel panel = new OptionPanel(activity);
        final TextView[] rows = new TextView[items.length];
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            rows[i] = panel.addAction(items[i], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    settingsMenuIndex = idx;
                    switch (idx) {
                        case 0: showPanel(panels.play()); break;
                        case 1: showPanel(panels.dolby()); break;
                        case 2: showPanel(panels.danmaku()); break;
                        case 3: showPanel(panels.recommend()); break;
                        case 4: showPanel(panels.ui()); break;
                        default: showPanel(panels.cache()); break;
                    }
                }
            });
            // 记住「最后一次停在的项」：二级面板返回、以及从「关闭」按上键回来，都落回这一项
            rows[i].setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) settingsMenuIndex = idx;
                }
            });
        }
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("设置  ·  BiTV v" + BuildConfig.VERSION_NAME)
                .setView(panel.view())
                .setNegativeButton("关闭", null)
                .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                // 「关闭」按钮在盒子上默认拿不到焦点，手动放开 + 把最后一排的下键指过去
                final android.widget.Button neg = dialog.getButton(
                        android.content.DialogInterface.BUTTON_NEGATIVE);
                if (neg != null) {
                    neg.setFocusable(true);
                    neg.setFocusableInTouchMode(true);
                }
                panel.setTailNextDownId(android.R.id.button2);
                dialog.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
                    @Override
                    public boolean onKey(android.content.DialogInterface dlg, int keyCode,
                                         android.view.KeyEvent e) {
                        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP
                                && dialog.getCurrentFocus() == neg) {
                            // 从「关闭」按上键回到刚才那一项
                            settingsFocusRow(rows, settingsMenuIndex);
                            return true;
                        }
                        return false;
                    }
                });
                // 从二级面板退回时焦点回到刚才点的那一项；首次打开落到第一项
                settingsFocusRow(rows, wantIdx);
            }
        });
        settingsRows = rows;
        settingsDialog = dialog;
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                // 关闭后清掉引用，下次点「设置」才会重新建
                if (settingsDialog == dialog) settingsDialog = null;
                settingsRows = null;
            }
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setWindowAnimations(R.style.DialogAnim);
        }
        dialog.show();
    }

    /** 一级设置菜单：把焦点摆到第 idx 项（越界就当第一项） */
    private void settingsFocusRow(final TextView[] rows, int idx) {
        if (idx < 0 || idx >= rows.length) idx = 0;
        final TextView row = rows[idx];
        final int token = ++settingsFocusToken;
        // 弹窗刚 show 时子 View 还没量完，requestFocus 会落空；隔几拍重试，抢到焦点就停。
        // 但重试必须先确认焦点没被挪走 —— 从二级面板按返回退回一级菜单后，用户立刻按下键，
        // 焦点已经移到下一行，这时 120/350ms 那一拍再 requestFocus 就会把焦点抢回原来那项，
        // 看起来就是「按下键焦点反而往上跳」（2.6 的回归）。
        for (final int delay : new int[]{0, 120, 350}) {
            row.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (token != settingsFocusToken) return;          // 有更新的定位请求，交给它
                    if (row.hasFocus()) return;
                    if (settingsFocusMovedElsewhere(row)) return;     // 用户自己按走了，别抢回来
                    row.requestFocus();
                }
            }, delay);
        }
    }

    /**
     * 一级设置弹窗的焦点是否已经被用户挪到同窗口的别的控件上（别的行 / 关闭按钮）。
     * 用 windowToken 判断「在同一个弹窗里」：弹窗刚 show、焦点还在 Activity 上时不算。
     */
    private boolean settingsFocusMovedElsewhere(View row) {
        if (settingsDialog == null || !settingsDialog.isShowing()) return false;
        View f = settingsDialog.getCurrentFocus();
        if (f == null || f == row) return false;
        Object token = f.getWindowToken();
        return token != null && token == row.getWindowToken();
    }

    private void showPanel(SettingsPanels.PanelSpec spec) {
        showPanelDialog(spec.title, spec.panel, spec.onOk);
    }

    /**
     * 二级面板通用：点确定保存后退回一级菜单（焦点仍停在这一项，方便连着改几项）；
     * 返回 / 取消也退回一级菜单。
     */
    private void showPanelDialog(String title, final OptionPanel panel, final Runnable onOk) {
        if (panelDialog != null && panelDialog.isShowing()) return;
        final AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(title)
                        .setView(panel.view())
                        .setPositiveButton("确定", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                onOk.run();
                                d.dismiss();
                                backToSettingsMenu();
                            }
                        })
                        .setNegativeButton("取消", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                d.dismiss();
                                backToSettingsMenu();
                            }
                        })
                        .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                // 和播放页设置面板同一个坑：AlertDialog 的「取消 / 确定」在盒子（TV 输入）上
                // 拿不到焦点，下键走到最后一排就顶死。手动放开焦点并接一条上下通道。
                final android.widget.Button pos = dialog.getButton(
                        android.content.DialogInterface.BUTTON_POSITIVE);
                final android.widget.Button neg = dialog.getButton(
                        android.content.DialogInterface.BUTTON_NEGATIVE);
                for (android.widget.Button b : new android.widget.Button[]{pos, neg}) {
                    if (b == null) continue;
                    b.setFocusable(true);
                    b.setFocusableInTouchMode(true);
                }
                panel.setTailNextDownId(android.R.id.button1);
                dialog.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
                    @Override
                    public boolean onKey(android.content.DialogInterface d, int keyCode,
                                         android.view.KeyEvent e) {
                        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                        View focus = dialog.getCurrentFocus();
                        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP
                                && (focus == pos || focus == neg)) {
                            panel.requestLastFocus();
                            return true;
                        }
                        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && pos != null) {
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
        // 遥控器返回键：AlertDialog 走 cancel，这里接住并回到一级设置
        dialog.setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(android.content.DialogInterface d) {
                backToSettingsMenu();
            }
        });
        panelDialog = dialog;
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                if (panelDialog == dialog) panelDialog = null;
                panels.cancelCdnSpeedTest();   // 面板关了：中断当前测速并作废旧线程
            }
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setWindowAnimations(R.style.DialogAnim);
        }
        dialog.show();
    }

    /** 二级面板退出来后回到一级设置菜单（避免直接掉回主页） */
    private void backToSettingsMenu() {
        if (!host.isUiAlive()) return;
        new android.os.Handler(activity.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                if (host.isUiAlive()) host.openCodecSettings();
            }
        });
    }

    /** 已登录时点右上角头像：账号菜单（退出登录 / 取消） */
    void showUserMenu() {
        accountMenu.showUserMenu();
    }

    /** 页面销毁：作废测速/缓存任务并关掉所有仍打开的设置 / 账号弹窗。 */
    void destroy() {
        panels.destroy();
        settingsFocusToken++;
        if (settingsDialog != null && settingsDialog.isShowing()) settingsDialog.dismiss();
        if (panelDialog != null && panelDialog.isShowing()) panelDialog.dismiss();
        accountMenu.destroy();
    }
}