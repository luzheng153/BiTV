package com.dsfish.bilitv.ui;

import android.text.TextUtils;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.Async;

import java.util.ArrayList;
import java.util.List;

/**
 * 收藏 Tab 的收藏夹数据加载与映射：
 * 拉取登录账号的收藏夹列表，补贴前 16 个封面并转换成卡片条目。
 * UI 状态、缓存和焦点处理仍由 HomeFeedLoader 负责。
 */
final class HomeFavFolderLoader {

    interface Callback {
        void onLoaded(List<CardItem> items);

        void onError(Exception e);
    }

    private Async.Job job;

    void load(AppCompatActivity activity, final Callback cb) {
        if (job != null) {
            job.cancel();
            job = null;
        }
        job = Async.go(activity, new Async.Task<List<CardItem>>() {
            @Override
            public List<CardItem> run() throws Exception {
                return fetchFolders();
            }
        }, new Async.Callback<List<CardItem>>() {
            @Override
            public void onSuccess(List<CardItem> items) {
                job = null;
                cb.onLoaded(items);
            }

            @Override
            public void onError(Exception e) {
                job = null;
                cb.onError(e);
            }
        });
    }

    void cancel() {
        if (job != null) {
            job.cancel();
            job = null;
        }
    }

    private static List<CardItem> fetchFolders() throws Exception {
        List<BiliApi.FavFolder> fs = BiliApi.favFolders();
        int n = Math.min(fs.size(), 16);
        for (int i = 0; i < n; i++) {
            BiliApi.FavFolder f = fs.get(i);
            if (TextUtils.isEmpty(f.cover)) f.cover = BiliApi.favFolderCover(f.id);
        }
        List<CardItem> items = new ArrayList<>();
        for (BiliApi.FavFolder f : fs) {
            CardItem c = new CardItem();
            c.type = CardItem.TYPE_FOLDER;
            c.mediaId = f.id;
            c.title = f.title;
            c.cover = f.cover;
            c.priv = f.priv;
            // 作者位：别人的收藏夹标出收藏者，自己的留空
            c.author = f.mine ? "" : ("@" + (f.upperName == null ? "" : f.upperName));
            // 时长位拿来显示视频数
            c.badge = f.mediaCount + " 个视频";
            if (!f.mine) c.corner = "收藏";
            else if (f.priv) c.corner = "私密";
            items.add(c);
        }
        return items;
    }
}