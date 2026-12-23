package com.dsfish.bilitv.util;

import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;

/**
 * CDN 换源纯逻辑（不依赖 Android，方便单测）。
 * 规则与原 BiliApi.cdnUrl / speedTestUrl 保持一致：
 * - akamai 签名绑域名，不换源；
 * - PCDN（mcdn / 裸 IP:端口）走 tf 代理；
 * - szbdyd 老域名从 xy_usource 取真实 host；
 * - 其余 /upgcxcode/ 地址只替换 host，保留 path 与 query。
 */
public final class CdnRules {

    public static final String PROXY_TF = "https://proxy-tf-all-ws.bilivideo.com/?url=";

    private CdnRules() {
    }

    public static String cdnUrl(String url, String host) {
        if (url == null || url.isEmpty()) return null;
        if (url.contains("akamaized.net")) return null;
        if (isMcdnUrl(url)) return PROXY_TF + encodeParam(url);
        if (url.contains("szbdyd.com")) {
            String real = szbdydHost(url);
            return real == null || real.isEmpty() ? null : swapHost(url, real);
        }
        if (host == null || host.isEmpty() || !url.contains("/upgcxcode/")) return null;
        if (host.equalsIgnoreCase(hostOf(url))) return null;
        return swapHost(url, host);
    }

    public static String speedTestUrl(String sample, String host) {
        if (sample == null || sample.isEmpty()) return null;
        if (isMcdnUrl(sample) || sample.contains("szbdyd.com")) return cdnUrl(sample, host);
        if (host == null || host.isEmpty()) return sample;
        if (host.equalsIgnoreCase(hostOf(sample))) return sample;
        if (!sample.contains("/upgcxcode/")) return null;
        return swapHost(sample, host);
    }

    /** PCDN 节点：mcdn.bilivideo.* 域名，或「裸 IP + 端口」形态 */
    public static boolean isMcdnUrl(String url) {
        try {
            URL u = new URL(url);
            String h = u.getHost();
            if (h == null) return false;
            h = h.toLowerCase(Locale.US);
            if (h.contains(".mcdn.bilivideo.")) return true;
            return h.matches("\\d{1,3}(\\.\\d{1,3}){3}") && u.getPort() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** 老域名 szbdyd.com 的真实 host 放在 xy_usource 参数里 */
    public static String szbdydHost(String url) {
        try {
            String q = new URL(url).getQuery();
            if (q == null || q.isEmpty()) return null;
            for (String kv : q.split("&")) {
                int eq = kv.indexOf('=');
                if (eq > 0 && "xy_usource".equals(kv.substring(0, eq))) {
                    String v = kv.substring(eq + 1);
                    return v.isEmpty() ? null : v;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static String hostOf(String url) {
        try {
            String h = new URL(url).getHost();
            return h == null ? "" : h.toLowerCase(Locale.US);
        } catch (Exception e) {
            return "";
        }
    }

    /** 只换 host，path 和 query 原样保留 */
    public static String swapHost(String url, String host) {
        try {
            URL u = new URL(url);
            String q = u.getQuery();
            return "https://" + host + u.getPath() + (q == null || q.isEmpty() ? "" : "?" + q);
        } catch (Exception e) {
            return null;
        }
    }

    /** 给 tf 代理用的 url 参数编码（空格必须是 %20，URLEncoder 会变 +） */
    public static String encodeParam(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }
}