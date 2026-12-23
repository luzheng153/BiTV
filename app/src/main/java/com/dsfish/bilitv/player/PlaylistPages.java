package com.dsfish.bilitv.player;

import com.dsfish.bilitv.api.BiliApi;

import java.util.ArrayList;
import java.util.List;

/**
 * 当前视频的分 P / 合集剧集数据与当前集定位。
 * 只负责数据本身与纯标题/下一集查询，面板渲染与播放器跳转由 PlaylistController 处理。
 */
final class PlaylistPages {

    static final int PAGE_SIZE = 14;

    private static boolean isEmpty(String s) {
        return s == null || s.isEmpty();
    }

    private final List<BiliApi.Pg> pages = new ArrayList<>();
    private String pagesBvid = "";
    private int curPage = 1;
    /** pages 是「合集」的剧集（换集要换 bvid），不是同一视频的分P */
    private boolean pagesIsSeason = false;

    int size() {
        return pages.size();
    }

    boolean isEmpty() {
        return pages.isEmpty();
    }

    BiliApi.Pg get(int index) {
        return pages.get(index);
    }

    String bvid() {
        return pagesBvid;
    }

    int curPage() {
        return curPage;
    }

    void setCurPage(int page) {
        curPage = page;
    }

    boolean isSeason() {
        return pagesIsSeason;
    }

    boolean hasNextItem() {
        return pages.size() > 1 && curPage < pages.size();
    }

    BiliApi.Pg nextPage() {
        if (pages.size() <= 1 || curPage >= pages.size()) return null;
        return pages.get(curPage);
    }

    /** 当前播放内容的完整标题：合集时带上「第 N 集 分集名」。 */
    String fullTitle(String title) {
        StringBuilder sb = new StringBuilder();
        if (!isEmpty(title)) sb.append(title);
        if (pages.size() > 1 && curPage >= 1 && curPage <= pages.size()) {
            BiliApi.Pg g = pages.get(curPage - 1);
            String ep = pagesIsSeason ? ("第" + g.page + "集") : ("P" + g.page);
            if (!isEmpty(g.part) && !sb.toString().contains(g.part)) {
                sb.append(sb.length() > 0 ? "\n" : "").append(ep).append(" ").append(g.part);
            }
        }
        return sb.toString();
    }

    /** 下一条的标题：只认下一个 P。 */
    String nextItemTitle() {
        if (pages.size() > 1 && curPage < pages.size()) {
            BiliApi.Pg g = pages.get(curPage);       // 列表下标 = page - 1
            if (pagesIsSeason) {
                return "第" + g.page + "集" + (isEmpty(g.part) ? "" : " " + g.part);
            }
            return isEmpty(g.part) ? ("P" + g.page) : ("P" + g.page + " " + g.part);
        }
        return "暂无下一条";
    }

    /** 取流成功后刷新分 P / 合集列表；返回 true 表示数据已更新。 */
    boolean setLoaded(String bvid, long oid, List<BiliApi.Pg> loadedPages) {
        if (loadedPages == null || loadedPages.isEmpty()
                || bvid == null || bvid.equals(pagesBvid)) return false;
        pagesBvid = bvid;
        pages.clear();
        pages.addAll(loadedPages);
        pagesIsSeason = !pages.isEmpty() && !isEmpty(pages.get(0).bvid);
        curPage = 1;
        for (BiliApi.Pg g : pages) {
            // 合集按 bvid 认当前是哪一集，分P 按 cid
            if (pagesIsSeason ? bvid.equals(g.bvid) : g.cid == oid) {
                curPage = g.page;
                break;
            }
        }
        return true;
    }

    /** 换了一个视频：清空旧分 P 数据。 */
    void clear() {
        pages.clear();
        pagesBvid = "";
        pagesIsSeason = false;
        curPage = 1;
    }

    /** 取当前页的分 P 列表，供 Activity 切 P 使用。 */
    BiliApi.Pg findPage(int page) {
        for (BiliApi.Pg g : pages) {
            if (g.page == page) return g;
        }
        return null;
    }
}