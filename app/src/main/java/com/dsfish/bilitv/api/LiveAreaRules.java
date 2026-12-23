package com.dsfish.bilitv.api;

import com.dsfish.bilitv.api.BiliApi.LiveArea;

/**
 * 直播分区树的纯规则：接口会在二级分区首位带一个聚合项（如「全部手游」），
 * 界面自己已经补了「全部」，这里统一剥离并按名称去重，避免二级菜单出现重复项。
 */
final class LiveAreaRules {
    private LiveAreaRules() {
    }

    static void addChild(LiveArea parent, int id, String name) {
        if (parent == null || name == null) return;
        name = name.trim();
        if (name.isEmpty() || name.startsWith("全部")) return;
        for (int i = 0; i < parent.children.size(); i++) {
            if (name.equals(parent.children.get(i).name)) return;
        }
        LiveArea c = new LiveArea();
        c.id = id;
        c.name = name;
        parent.children.add(c);
    }
}