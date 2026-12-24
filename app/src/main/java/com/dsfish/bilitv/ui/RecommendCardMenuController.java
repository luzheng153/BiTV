package com.dsfish.bilitv.ui;

import android.text.TextUtils;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Sp;

import java.util.List;

/**
 * 推荐 Tab 视频卡片长按菜单：点不感兴趣 / 拉黑这个UP主。
 *
 * 接口按 PiliPlus 与 B 站首页实现：
 * - 不感兴趣：/x/web-interface/feedback/dislike（WBI 空查询签名，reason_id=1）
 * - 拉黑：/x/relation/modify（act=5, re_src=11）
 * 操作成功后只移除当前推荐列表里的对应卡片并同步内存缓存；失败保留卡片并 Toast 原因。
 */
final class RecommendCardMenuController {

    interface Host {
        boolean isUiAlive();

        int getCurrentTab();
    }

    private final AppCompatActivity activity;
    private final Host host;
    private final CardAdapter adapter;
    private final HomeFeedLoader feed;
    private final HomeFocusNavigator focusNav;

    private AlertDialog menuDialog;
    private Async.Job actionJob;
    private boolean actionRunning;

    RecommendCardMenuController(AppCompatActivity activity, Host host, CardAdapter adapter,
                                HomeFeedLoader feed, HomeFocusNavigator focusNav) {
        this.activity = activity;
        this.host = host;
        this.adapter = adapter;
        this.feed = feed;
        this.focusNav = focusNav;
    }

    /** 弹窗显示中或上一次请求还没回来：长按不再叠菜单。 */
    boolean isShowing() {
        return actionRunning || (menuDialog != null && menuDialog.isShowing());
    }

    /** 显示两行操作面板；返回 true 表示菜单已弹出（或已在显示）。 */
    boolean show(final CardItem item) {
        if (!host.isUiAlive() || item == null || TextUtils.isEmpty(item.bvid)) return false;
        if (isShowing()) return true;
        if (host.getCurrentTab() != MainActivity.TAB_RCMD) return false;

        final OptionPanel panel = new OptionPanel(activity);
        final String blockTarget = blockTarget(item);
        panel.addAction("不感兴趣", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissMenu();
                doDislike(item);
            }
        });
        panel.addAction("拉黑" + blockTarget, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissMenu();
                doBlockUp(item);
            }
        });

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("推荐操作")
                .setView(panel.view())
                .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                panel.requestFirstFocus();
                panel.view().postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (!dialog.isShowing()) return;
                        View focused = dialog.getCurrentFocus();
                        if (focused == null || !isInsidePanel(focused, panel.view())) {
                            panel.requestFirstFocus();
                        }
                    }
                }, 120);
            }
        });
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                if (menuDialog == dialog) menuDialog = null;
            }
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setWindowAnimations(R.style.DialogAnim);
        }
        menuDialog = dialog;
        dialog.show();
        return true;
    }

    private void doDislike(final CardItem item) {
        if (!ensureLogin()) return;
        final long aid = item.aid > 0 ? item.aid : BiliApi.bv2av(item.bvid);
        if (aid <= 0) {
            Toast.makeText(activity, "这条推荐缺少视频信息，暂时不能操作",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final String bvid = item.bvid;
        final long mid = item.mid;
        final String trackId = item.recTrackId == null ? "" : item.recTrackId;
        final String gotoName = TextUtils.isEmpty(item.recGoto) ? "av" : item.recGoto;
        runAction("不感兴趣提交失败", new Async.Task<Void>() {
            @Override
            public Void run() throws Exception {
                BiliApi.recommendDislike(aid, mid, trackId, gotoName);
                return null;
            }
        }, new ActionCallback() {
            @Override
            public void onSuccess() {
                removeVideo(bvid);
                Toast.makeText(activity, "已减少此类推荐", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void doBlockUp(final CardItem item) {
        if (!ensureLogin()) return;
        if (item.mid <= 0) {
            Toast.makeText(activity, "这条推荐缺少 UP 主信息，暂时不能拉黑",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final long mid = item.mid;
        final String author = blockTarget(item);
        runAction("拉黑 UP 主失败", new Async.Task<Void>() {
            @Override
            public Void run() throws Exception {
                BiliApi.blockUp(mid);
                return null;
            }
        }, new ActionCallback() {
            @Override
            public void onSuccess() {
                removeUp(mid);
                Toast.makeText(activity, "已拉黑 " + author, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private interface ActionCallback {
        void onSuccess();
    }

    private void runAction(final String fallback, Async.Task<Void> task,
                           final ActionCallback callback) {
        if (actionJob != null) actionJob.cancel();
        actionRunning = true;
        actionJob = Async.go(activity, task, new Async.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                actionRunning = false;
                actionJob = null;
                if (!host.isUiAlive()) return;
                callback.onSuccess();
            }

            @Override
            public void onError(Exception e) {
                actionRunning = false;
                actionJob = null;
                if (!host.isUiAlive()) return;
                String msg = e == null || TextUtils.isEmpty(e.getMessage())
                        ? fallback : e.getMessage();
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 拉黑选项/成功提示里显示的 UP 主标识：优先昵称，缺失时退回数字 UID。 */
    private static String blockTarget(CardItem item) {
        if (item == null) return "该UP主";
        String name = CardAdapter.clean(item.author);
        if (!TextUtils.isEmpty(name)) return name;
        if (item.mid > 0) return String.valueOf(item.mid);
        return "该UP主";
    }

    private boolean ensureLogin() {
        if (Sp.isLogin()) return true;
        Toast.makeText(activity, "请先登录后再操作", Toast.LENGTH_SHORT).show();
        return false;
    }

    /** 从当前推荐列表移除这一条（只按 bvid 精确定位，刷新过也不会误删别的卡片）。 */
    private void removeVideo(String bvid) {
        if (host.getCurrentTab() != MainActivity.TAB_RCMD) return;
        int pos = -1;
        List<CardItem> data = adapter.getData();
        for (int i = 0; i < data.size(); i++) {
            CardItem c = data.get(i);
            if (c != null && bvid.equals(c.bvid)) {
                pos = i;
                break;
            }
        }
        if (pos < 0) return;
        adapter.removeAt(pos);
        onCardRemoved(pos);
    }

    /** 拉黑成功后移除当前推荐列表里同一 UP 的所有卡片。 */
    private void removeUp(long mid) {
        if (host.getCurrentTab() != MainActivity.TAB_RCMD) return;
        int preferredPos = focusNav.focusedItemPosition();
        int removed = 0;
        List<CardItem> data = adapter.getData();
        for (int i = data.size() - 1; i >= 0; i--) {
            CardItem c = data.get(i);
            if (c != null && c.mid == mid) {
                adapter.removeAt(i);
                removed++;
            }
        }
        if (removed == 0) return;
        onCardRemoved(preferredPos < 0 ? 0 : preferredPos);
    }

    private void onCardRemoved(int preferredPos) {
        if (adapter.getItemCount() == 0) {
            feed.saveCacheForTab(MainActivity.TAB_RCMD);
            feed.reloadCurrentList(false);
            return;
        }
        feed.saveCacheForTab(MainActivity.TAB_RCMD);
        focusNav.focusAfterRemoval(preferredPos);
    }

    private boolean isInsidePanel(View view, View panelRoot) {
        View p = view;
        while (p != null) {
            if (p == panelRoot) return true;
            if (!(p.getParent() instanceof View)) return false;
            p = (View) p.getParent();
        }
        return false;
    }

    private void dismissMenu() {
        if (menuDialog != null && menuDialog.isShowing()) menuDialog.dismiss();
        menuDialog = null;
    }

    void destroy() {
        dismissMenu();
        if (actionJob != null) actionJob.cancel();
        actionJob = null;
        actionRunning = false;
    }
}