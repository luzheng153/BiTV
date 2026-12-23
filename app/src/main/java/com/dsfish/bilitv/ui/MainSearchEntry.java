package com.dsfish.bilitv.ui;

import android.app.Activity;
import android.content.Intent;
import android.text.TextUtils;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.util.Anim;

/** 首页搜索入口：打开搜索输入页、回填关键词并在取消时把焦点还给推荐 Tab。 */
final class MainSearchEntry {

    private static final int REQ_SEARCH = 1001;

    private final AppCompatActivity activity;
    private final HomeControllerProvider controllers;
    private final MainTabController tabs;

    /** 搜索输入页取消返回后，等 onResume 完成再抢焦点到推荐标签 */
    private boolean focusRcmdOnResume = false;

    MainSearchEntry(AppCompatActivity activity, HomeControllerProvider controllers, MainTabController tabs) {
        this.activity = activity;
        this.controllers = controllers;
        this.tabs = tabs;
    }

    void open() {
        Intent i = new Intent(activity, SearchActivity.class);
        i.putExtra(SearchActivity.EXTRA_KEYWORD, controllers.search().getKeyword());
        activity.startActivityForResult(i, REQ_SEARCH);
        Anim.open(activity, Anim.PAGE_IN);
    }

    void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_SEARCH) return;
        if (resultCode == Activity.RESULT_OK && data != null) {
            String kw = data.getStringExtra(SearchActivity.EXTRA_KEYWORD);
            if (!TextUtils.isEmpty(kw)) {
                SearchController search = controllers.search();
                search.setKeyword(kw);
                search.resetForNewKeyword(); // 新关键词：分类回「视频」、排序回默认
                tabs.switchToSearchResults();
            }
        } else {
            // 输入页按返回取消：回推荐 Tab。系统的焦点恢复发生在 onResume 之后，
            // 所以这里只挂标志，onResume 里延迟抢焦点。
            tabs.switchTab(MainActivity.TAB_RCMD, false, false);
            focusRcmdOnResume = true;
        }
    }

    void onResume() {
        if (focusRcmdOnResume) {
            focusRcmdOnResume = false;
            tabs.focusRcmdTabDelayed();
        }
    }
}