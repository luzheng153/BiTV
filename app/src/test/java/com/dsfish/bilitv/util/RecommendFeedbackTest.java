package com.dsfish.bilitv.util;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RecommendFeedbackTest {

    @Test
    public void dislikeFormUsesOfficialWebFieldsAndReasonOne() {
        Map<String, String> f = RecommendFeedback.dislikeForm(
                12345L, 678L, "track-abc", "av", "csrf-token");
        assertEquals("100", f.get("app_id"));
        assertEquals("5", f.get("platform"));
        assertEquals(RecommendFeedback.FEEDBACK_SPMID, f.get("spmid"));
        assertEquals("av", f.get("goto"));
        assertEquals("12345", f.get("id"));
        assertEquals("678", f.get("mid"));
        assertEquals("track-abc", f.get("track_id"));
        assertEquals("1", f.get("feedback_page"));
        assertEquals("1", f.get("reason_id"));
        assertEquals("csrf-token", f.get("csrf"));
    }

    @Test
    public void dislikeFormDefaultsGotoAndKeepsEmptyContextWithoutFaking() {
        Map<String, String> f = RecommendFeedback.dislikeForm(12345L, 0L, null, "", null);
        assertEquals("av", f.get("goto"));
        assertFalse(f.containsKey("mid"));
        assertEquals("", f.get("track_id"));
        assertFalse(f.containsKey("csrf"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void dislikeFormRejectsMissingAid() {
        RecommendFeedback.dislikeForm(0L, 1L, "", "av", "csrf");
    }

    @Test
    public void blockUpFormMatchesRelationModifyActFive() {
        Map<String, String> f = RecommendFeedback.blockUpForm(42L, "csrf-x",
                "UA with \"quotes\"");
        assertEquals("42", f.get("fid"));
        assertEquals("5", f.get("act"));
        assertEquals("11", f.get("re_src"));
        assertEquals("web_main", f.get("gaia_source"));
        assertEquals(RecommendFeedback.RELATION_SPMID, f.get("spmid"));
        assertTrue(f.get("extend_content").contains("\"entity_id\":42"));
        assertTrue(f.get("extend_content").contains("UA with \\\"quotes\\\""));
        assertEquals("csrf-x", f.get("csrf"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void blockUpFormRejectsMissingMid() {
        RecommendFeedback.blockUpForm(0L, "csrf", "ua");
    }

    @Test
    public void followFormUsesActOneAndUnfollowUsesActTwo() {
        Map<String, String> follow = RecommendFeedback.followForm(42L, true, "csrf-x", "UA");
        assertEquals("42", follow.get("fid"));
        assertEquals("1", follow.get("act"));
        assertEquals("11", follow.get("re_src"));
        assertEquals("web_main", follow.get("gaia_source"));
        assertEquals(RecommendFeedback.RELATION_SPMID, follow.get("spmid"));
        assertTrue(follow.get("extend_content").contains("\"entity_id\":42"));
        assertTrue(follow.get("extend_content").contains("\"fp\":\"UA\""));
        assertEquals("csrf-x", follow.get("csrf"));

        Map<String, String> unfollow = RecommendFeedback.followForm(42L, false, "csrf-y", "UA");
        assertEquals("2", unfollow.get("act"));
        assertEquals("42", unfollow.get("fid"));
        assertEquals("csrf-y", unfollow.get("csrf"));
    }

    @Test
    public void followFormOmitsEmptyCsrf() {
        Map<String, String> f = RecommendFeedback.followForm(42L, true, null, "UA");
        assertFalse(f.containsKey("csrf"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void followFormRejectsMissingMid() {
        RecommendFeedback.followForm(0L, true, "csrf", "ua");
    }

    @Test
    public void blockUpQueryAndRefererAreEncoded() {
        String q = RecommendFeedback.blockUpQuery();
        assertTrue(q.contains("statistics=%7B%22appId%22%3A100"));
        assertTrue(q.contains("x-bili-device-req-json=%7B%22platform%22"));
        assertEquals("https://space.bilibili.com/42/dynamic",
                RecommendFeedback.blockUpReferer(42L));
    }

    @Test
    public void errorMessageMapsAuthAndRiskCodes() {
        assertEquals("请先登录", RecommendFeedback.errorMessage(-101, "账号未登录", "失败"));
        assertEquals("登录已失效，请重新登录",
                RecommendFeedback.errorMessage(-111, "csrf 校验失败", "失败"));
        assertEquals("请求被风控拦截，请稍后再试",
                RecommendFeedback.errorMessage(-412, "请求被拦截", "失败"));
        assertEquals("服务端说明", RecommendFeedback.errorMessage(1, "服务端说明", "失败"));
        assertEquals("失败（99）", RecommendFeedback.errorMessage(99, "0", "失败"));
    }
}