package com.dsfish.bilitv.player;

import com.google.android.exoplayer2.PlaybackException;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlaybackErrorRulesTest {

    /** 类名包含 DecoderInitializationException，模拟 ExoPlayer 解码器初始化异常链。 */
    private static final class FakeDecoderInitializationException extends Exception {
        FakeDecoderInitializationException() {
            super("fake");
        }
    }

    private static PlaybackException error(int code) {
        return new PlaybackException("test", null, code);
    }

    @Test
    public void nullErrorIsNotClassified() {
        assertFalse(PlaybackErrorRules.isDecoderInitError(null));
        assertFalse(PlaybackErrorRules.isVideoCodecError(null));
        assertFalse(PlaybackErrorRules.isIoError(null));
    }

    @Test
    public void decoderInitAndQueryFailuresAreDecoderInitErrors() {
        assertTrue(PlaybackErrorRules.isDecoderInitError(
                error(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)));
        assertTrue(PlaybackErrorRules.isDecoderInitError(
                error(PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED)));
        assertFalse(PlaybackErrorRules.isDecoderInitError(
                error(PlaybackException.ERROR_CODE_DECODING_FAILED)));
    }

    @Test
    public void allVideoCodecFailuresMapToCodecFallback() {
        int[] codecCodes = {
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
        };
        for (int code : codecCodes) {
            PlaybackException e = error(code);
            assertTrue("code=" + code, PlaybackErrorRules.isVideoCodecError(e));
            assertFalse("code=" + code, PlaybackErrorRules.isIoError(e));
        }
    }

    @Test
    public void decoderInitCauseIsDetectedThroughNestedCauses() {
        Throwable decoder = new FakeDecoderInitializationException();
        Throwable wrapped = new RuntimeException("outer", decoder);
        assertTrue(PlaybackErrorRules.isDecoderInitError(
                new PlaybackException("test", wrapped, PlaybackException.ERROR_CODE_UNSPECIFIED)));
        assertTrue(PlaybackErrorRules.isVideoCodecError(
                new PlaybackException("test", wrapped, PlaybackException.ERROR_CODE_UNSPECIFIED)));
    }

    @Test
    public void ioFailuresAreIoErrors() {
        int[] ioCodes = {
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
                PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
                PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
        };
        for (int code : ioCodes) {
            PlaybackException e = error(code);
            assertTrue("code=" + code, PlaybackErrorRules.isIoError(e));
            assertFalse("code=" + code, PlaybackErrorRules.isVideoCodecError(e));
        }
    }

    @Test
    public void unrelatedErrorMatchesNoRule() {
        PlaybackException e = error(PlaybackException.ERROR_CODE_UNSPECIFIED);
        assertFalse(PlaybackErrorRules.isDecoderInitError(e));
        assertFalse(PlaybackErrorRules.isVideoCodecError(e));
        assertFalse(PlaybackErrorRules.isIoError(e));
    }
}