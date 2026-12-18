package dev.relay.tv.player

import androidx.media3.common.C
import androidx.media3.exoplayer.RendererCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Relay's FFmpeg video decoder must never outrank the device's own decoder for pictures over 1080p: Media3 keeps the
 * renderer with the strictly higher support, and the device decoder often says "beyond limits" for 4K it plays fine.
 */
class SoftwareVideoCapTest {
    private val handled = RendererCapabilities.create(C.FORMAT_HANDLED, RendererCapabilities.ADAPTIVE_SEAMLESS, RendererCapabilities.TUNNELING_NOT_SUPPORTED)

    @Test fun fourKAndCinemaCropsAreBeyondTheSoftwareDecoder() {
        assertTrue(SoftwareVideoCap.exceeds(3840, 2160))
        assertTrue(SoftwareVideoCap.exceeds(3840, 1600))
        assertTrue(SoftwareVideoCap.exceeds(2560, 1440))
        assertTrue("portrait 4K", SoftwareVideoCap.exceeds(2160, 3840))
    }

    @Test fun upTo1080pAndUnknownSizesStayWithIt() {
        assertFalse(SoftwareVideoCap.exceeds(1920, 1080))
        assertFalse(SoftwareVideoCap.exceeds(1920, 1088))
        assertFalse(SoftwareVideoCap.exceeds(1920, 800))
        assertFalse(SoftwareVideoCap.exceeds(1280, 720))
        assertFalse("size not known yet", SoftwareVideoCap.exceeds(-1, -1))
    }

    @Test fun overSizedPicturesLoseToADeviceDecoderThatSaysBeyondLimits() {
        val capped = SoftwareVideoCap.cap(handled, 3840, 1600)
        assertEquals(C.FORMAT_EXCEEDS_CAPABILITIES, RendererCapabilities.getFormatSupport(capped))
        assertEquals("the rest of the flags are kept", RendererCapabilities.ADAPTIVE_SEAMLESS, RendererCapabilities.getAdaptiveSupport(capped))
        // Media3's rule: a renderer replaces the best only when its support is strictly higher; the device decoder
        // (listed first) says EXCEEDS too, so it keeps the track.
        val device = C.FORMAT_EXCEEDS_CAPABILITIES
        assertFalse(RendererCapabilities.getFormatSupport(capped) > device)
    }

    @Test fun smallPicturesAndOtherAnswersAreUntouched() {
        assertEquals(handled, SoftwareVideoCap.cap(handled, 1920, 1080))
        val unsupported = RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
        assertEquals(unsupported, SoftwareVideoCap.cap(unsupported, 3840, 2160))
    }
}
