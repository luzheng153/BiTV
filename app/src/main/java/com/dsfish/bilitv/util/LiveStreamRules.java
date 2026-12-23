package com.dsfish.bilitv.util;

/** 直播流解析与选择规则（纯逻辑，方便单测） */
public final class LiveStreamRules {

    public static final String KIND_HLS_TS = "hls_ts";
    public static final String KIND_HLS_FMP4 = "hls_fmp4";
    public static final String KIND_FLV = "flv";

    private LiveStreamRules() {
    }

    /** 将接口 protocol_name / format_name 映射为可播放类型，不支持返回 null（AV1 等也在 codec 层过滤） */
    public static String streamKind(String protocol, String formatName) {
        if ("http_hls".equals(protocol) && "ts".equals(formatName)) return KIND_HLS_TS;
        if ("http_hls".equals(protocol) && "fmp4".equals(formatName)) return KIND_HLS_FMP4;
        if ("http_stream".equals(protocol) && "flv".equals(formatName)) return KIND_FLV;
        return null;
    }

    /** 按偏好返回编码尝试顺序：HEVC 优先或 AVC 优先 */
    public static String[] codecOrder(int preferCodec) {
        return preferCodec == 12 ? new String[]{"hevc", "avc"} : new String[]{"avc", "hevc"};
    }

    /** 同一路直播多个 host 拼完整地址：host + base_url + extra */
    public static String fullUrl(String host, String base, String extra) {
        if (host == null || host.isEmpty() || base == null || base.isEmpty()) return null;
        return host + base + (extra == null ? "" : extra);
    }
}