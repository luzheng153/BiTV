package com.dsfish.bilitv.api;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BiliRequestMessageTest {

    @Test
    public void fallsBackToCodeWhenMessageEmptyOrNull() {
        assertEquals("接口错误 -412", BiliRequest.apiErrorMessage(-412, ""));
        assertEquals("接口错误 -412", BiliRequest.apiErrorMessage(-412, "   "));
        assertEquals("接口错误 -412", BiliRequest.apiErrorMessage(-412, null));
        assertEquals("接口错误 -412", BiliRequest.apiErrorMessage(-412, "null"));
        assertEquals("接口错误 -412", BiliRequest.apiErrorMessage(-412, "NULL"));
    }

    @Test
    public void keepsRealMessage() {
        assertEquals("请求过于频繁，请稍后再试", BiliRequest.apiErrorMessage(-412, " 请求过于频繁，请稍后再试 "));
    }
}