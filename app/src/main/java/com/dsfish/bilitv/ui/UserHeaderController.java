package com.dsfish.bilitv.ui;

import android.content.Intent;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.request.RequestOptions;
import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Anim;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Sp;

/**
 * 首页右上角账号区域：头像 / 登录提示的显示、昵称定时刷新、扫码登录入口与退出登录后的刷新。
 */
final class UserHeaderController {

    interface Host {
        boolean isUiAlive();

        int getCurrentTab();

        void reopenCurrentTab(int tab);

        void showUserMenu();
    }

    private static final long USER_REFRESH_MIN_MS = 60_000L;

    private final AppCompatActivity activity;
    private final Host host;
    private final ImageView userFace;
    private final View userArea;
    private final TextView userLoginTip;

    private int userReqSeq = 0;
    private Async.Job userJob;
    private long lastUserRefreshAt = 0;
    /** 上次 updateUser 看到的登录态：未登录 -> 已登录时自动刷新当前需要登录的 Tab */
    private boolean lastLoginState;
    /** 启动阶段先不发昵称网络请求，等推荐页出来后由 onStartupReady() 放行 */
    private boolean startupNetworkDeferred = true;

    UserHeaderController(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        this.lastLoginState = Sp.isLogin();
        this.userFace = activity.findViewById(R.id.user_face);
        this.userArea = activity.findViewById(R.id.user_area);
        this.userLoginTip = activity.findViewById(R.id.user_login_tip);

        userArea.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 已登录 → 弹出账号菜单（含退出登录）；未登录 → 去扫码登录
                if (Sp.isLogin()) {
                    host.showUserMenu();
                } else {
                    openLogin();
                }
            }
        });
        userArea.setOnFocusChangeListener(FocusEffect.INSTANCE);
    }

    View getUserArea() {
        return userArea;
    }

    void openLogin() {
        activity.startActivity(new Intent(activity, LoginActivity.class));
        Anim.open(activity, Anim.PAGE_IN);
    }

    void updateUser() {
        boolean loginNow = Sp.isLogin();
        if (loginNow && !lastLoginState) {
            // 扫码登录成功返回 / 在别处登录后回到主页：登录态从无到有，刷新头像并重开依赖登录的 Tab，
            // 否则动态 / 关注 / 历史 / 收藏还停在「需要登录」或空列表
            lastLoginState = true;
            lastUserRefreshAt = 0;
            refreshUserName();
            int tab = host.getCurrentTab();
            if (tab == MainActivity.TAB_DYNAMIC || tab == MainActivity.TAB_FOLLOW
                    || tab == MainActivity.TAB_HISTORY || tab == MainActivity.TAB_FAV) {
                host.reopenCurrentTab(tab);
            }
        } else if (!loginNow && lastLoginState) {
            lastLoginState = false;
            refreshUserName();
        }
        if (!loginNow) return;
        if (startupNetworkDeferred) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastUserRefreshAt > 0 && now - lastUserRefreshAt < USER_REFRESH_MIN_MS) return;
        lastUserRefreshAt = now;
        final int seq = ++userReqSeq;
        if (userJob != null) userJob.cancel();
        userJob = Async.go(activity, new Async.Task<String>() {
            @Override
            public String run() throws Exception {
                return BiliApi.navName();
            }
        }, new Async.Callback<String>() {
            @Override
            public void onSuccess(String name) {
                if (!host.isUiAlive() || seq != userReqSeq) return;
                refreshUserName();
            }

            @Override
            public void onError(Exception e) {
            }
        });
    }

    /** 推荐页已经显示后放行昵称联网刷新，避免启动时和推荐请求抢 Async 线程池。 */
    void onStartupReady() {
        if (!startupNetworkDeferred) return;
        startupNetworkDeferred = false;
        updateUser();
    }

    /** 右上角账号区域：已登录显示头像，未登录显示「登录」两个字 */
    void refreshUserName() {
        boolean login = Sp.isLogin();
        String face = Sp.get("face", "");
        int pad = (int) (18 * activity.getResources().getDisplayMetrics().density);

        if (login && !TextUtils.isEmpty(face)) {
            userLoginTip.setVisibility(View.GONE);
            userFace.setVisibility(View.VISIBLE);
            userArea.setPadding(0, 0, 0, 0);
            Glide.with(activity)
                    .load(face)
                    .apply(new RequestOptions().circleCrop()
                            .override(128, 128)
                            .format(DecodeFormat.PREFER_RGB_565)
                            .placeholder(R.drawable.bg_face)
                            .error(R.drawable.bg_face))
                    .into(userFace);
            return;
        }

        // 未登录（或拿不到头像）：显示文字
        Glide.with(activity).clear(userFace);
        userFace.setVisibility(View.GONE);
        userArea.setPadding(pad, 0, pad, 0);
        if (login) {
            // 已登录但没有头像：显示昵称首字
            String name = Sp.get("uname", "");
            userLoginTip.setText(TextUtils.isEmpty(name) ? "我" : name.substring(0, 1));
        } else {
            userLoginTip.setText("登录");
        }
        userLoginTip.setVisibility(View.VISIBLE);
    }

    void onLoggedOut() {
        if (!host.isUiAlive()) return;
        lastLoginState = false;
        userReqSeq++;               // 作废退出登录前还在飞的昵称请求
        if (userJob != null) {
            userJob.cancel();
            userJob = null;
        }
        lastUserRefreshAt = 0;      // 退出登录后，下次登录回来立刻重新拉一次昵称
        refreshUserName();
        Toast.makeText(activity, "已退出登录", Toast.LENGTH_SHORT).show();
        // 重新加载当前 Tab：动态 / 历史 / 关注开播会提示需要登录
        int keep = host.getCurrentTab();
        if (keep >= 0) {
            host.reopenCurrentTab(keep);
        }
    }

    void destroy() {
        userReqSeq++;
        if (userJob != null) {
            userJob.cancel();
            userJob = null;
        }
    }
}