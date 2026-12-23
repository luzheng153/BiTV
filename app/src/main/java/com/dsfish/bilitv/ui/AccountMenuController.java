package com.dsfish.bilitv.ui;

import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Sp;

/**
 * 首页右上角账号菜单：退出登录 / 取消。
 * 只负责账号弹窗与退出请求，退出后的首页刷新交给 Host。
 */
final class AccountMenuController {

    interface Host {
        void onLoggedOut();
    }

    /** 账号菜单弹窗（防止连点叠两层，也方便内部 dismiss） */
    private AlertDialog userMenuDialog;
    private Async.Job logoutJob;

    private final AppCompatActivity activity;
    private final Host host;

    AccountMenuController(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    /** 已登录时点右上角头像：账号菜单（退出登录 / 取消） */
    void showUserMenu() {
        String name = Sp.get("uname", "");
        String title = TextUtils.isEmpty(name) ? "已登录" : name;
        // v3.2.1：改用 OptionPanel 两行 —— AlertDialog.setItems 的 ListView 在盒子上拿不到行焦点
        // （一级设置菜单早就因此换掉了，账号菜单一直漏着）
        final OptionPanel panel = new OptionPanel(activity);
        final TextView rowLogout = panel.addAction("退出登录",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (userMenuDialog != null && userMenuDialog.isShowing()) userMenuDialog.dismiss();
                        doLogout();
                    }
                });
        panel.addAction("取消", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (userMenuDialog != null && userMenuDialog.isShowing()) userMenuDialog.dismiss();
            }
        });
        final AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(title)
                        .setView(panel.view())
                        .setNegativeButton("取消", null)
                        .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                // 「取消」按钮手动放开焦点 + 面板最后一排下键指过去（和二级设置面板同一套）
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
                            rowLogout.requestFocus();
                            return true;
                        }
                        return false;
                    }
                });
                // 弹窗刚 show 时子 View 可能还没量完，requestFocus 会落空：隔一拍补一次
                for (int delay : new int[]{0, 120}) {
                    rowLogout.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!dialog.isShowing()) return;
                            View f = dialog.getCurrentFocus();
                            if (f == rowLogout || f == neg) return;
                            if (f != null && f != rowLogout
                                    && f.getWindowToken() == rowLogout.getWindowToken()) return;
                            rowLogout.requestFocus();
                        }
                    }, delay);
                }
            }
        });
        userMenuDialog = dialog;
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                if (userMenuDialog == dialog) userMenuDialog = null;
            }
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setWindowAnimations(R.style.DialogAnim);
        }
        dialog.show();
    }

    private void doLogout() {
        Toast.makeText(activity, "正在退出登录…", Toast.LENGTH_SHORT).show();
        if (logoutJob != null) logoutJob.cancel();
        logoutJob = Async.go(activity, new Async.Task<Void>() {
            @Override
            public Void run() {
                BiliApi.logout();
                return null;
            }
        }, new Async.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                host.onLoggedOut();
            }

            @Override
            public void onError(Exception e) {
                host.onLoggedOut();
            }
        });
    }

    void destroy() {
        if (logoutJob != null) {
            logoutJob.cancel();
            logoutJob = null;
        }
        if (userMenuDialog != null && userMenuDialog.isShowing()) userMenuDialog.dismiss();
    }
}