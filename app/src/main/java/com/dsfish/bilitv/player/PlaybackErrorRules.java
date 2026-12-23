package com.dsfish.bilitv.player;

import com.google.android.exoplayer2.PlaybackException;

/** 播放错误分类：把 ExoPlayer 的错误码翻译成播放器可执行的恢复策略。 */
final class PlaybackErrorRules {

    /** 是否是「解码器起不来」这类错误。 */
    static boolean isDecoderInitError(PlaybackException e) {
        if (e == null) return false;
        if (e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || e.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED) {
            return true;
        }
        Throwable t = e.getCause();
        int guard = 0;
        while (t != null && guard++ < 8) {
            if (t.getClass().getName().contains("DecoderInitializationException")) return true;
            t = t.getCause();
        }
        return false;
    }

    /**
     * 「这一路视频解不出来」的判定，比 isDecoderInitError 宽一档。
     * HEVC 在这台机器上不只会在初始化时失败，跑到一半报 DECODING_FAILED /
     * FORMAT_EXCEEDS_CAPABILITIES 也常见，这些同样该退回 AVC。
     */
    static boolean isVideoCodecError(PlaybackException e) {
        if (e == null) return false;
        switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
            case PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES:
                return true;
            default:
                return isDecoderInitError(e);
        }
    }

    /** 是否是「网络 / 分片读不动」这类错误（换源能救，不是解码器的问题）。 */
    static boolean isIoError(PlaybackException e) {
        if (e == null) return false;
        switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_IO_UNSPECIFIED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
            case PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE:
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS:
            case PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND:
            case PlaybackException.ERROR_CODE_IO_NO_PERMISSION:
            case PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED:
            case PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE:
                return true;
            default:
                return false;
        }
    }

    private PlaybackErrorRules() {
    }
}