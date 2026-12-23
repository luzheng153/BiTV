package com.dsfish.bilitv.api;

import com.dsfish.bilitv.api.BiliApi.LiveArea;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LiveAreaRulesTest {

    @Test
    public void filtersAggregateAllItemsAndTrimsNames() {
        LiveArea parent = new LiveArea();
        LiveAreaRules.addChild(parent, 1, " 全部 ");
        LiveAreaRules.addChild(parent, 2, "全部手游");
        LiveAreaRules.addChild(parent, 3, "");
        LiveAreaRules.addChild(parent, 4, null);
        LiveAreaRules.addChild(parent, 5, "  原神 ");

        assertEquals(1, parent.children.size());
        assertEquals(5, parent.children.get(0).id);
        assertEquals("原神", parent.children.get(0).name);
    }

    @Test
    public void dedupesChildrenByName() {
        LiveArea parent = new LiveArea();
        LiveAreaRules.addChild(parent, 1, "王者荣耀");
        LiveAreaRules.addChild(parent, 2, "王者荣耀");
        LiveAreaRules.addChild(parent, 3, "英雄联盟");

        assertEquals(2, parent.children.size());
        assertEquals("王者荣耀", parent.children.get(0).name);
        assertEquals(1, parent.children.get(0).id);
        assertEquals("英雄联盟", parent.children.get(1).name);
    }

    @Test
    public void addsToParentWithExistingRecommendItem() {
        LiveArea parent = new LiveArea();
        LiveArea existing = new LiveArea();
        existing.id = 7;
        existing.name = "推荐";
        parent.children.add(existing);

        LiveAreaRules.addChild(parent, 8, "手游");
        assertTrue(parent.children.size() == 2);
        assertFalse(parent.children.get(1).name.startsWith("全部"));
    }
}