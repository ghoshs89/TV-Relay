package dev.relay.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AudioProcessorsTest {
    @Test
    fun boostRaisesQuietSoundByTheDecibelsAsked() {
        val d = Dynamics(48_000, 6, night = false)
        val f = floatArrayOf(0.1f, -0.1f)
        d.frame(f, 2)
        assertEquals(0.1995f, f[0], 0.002f)
        assertEquals(-0.1995f, f[1], 0.002f)
    }

    @Test
    fun nothingEverPassesFullScale() {
        val d = Dynamics(48_000, 9, night = false)
        for (x in listOf(0.5f, 0.9f, 1f, -1f)) {
            val f = floatArrayOf(x)
            d.frame(f, 1)
            assertTrue("$x -> ${f[0]}", abs(f[0]) <= 1f)
        }
        assertEquals(0.5f, Dynamics.softClip(0.5f), 0f)
        assertTrue(Dynamics.softClip(5f) <= 1f)
    }

    @Test
    fun nightModeNarrowsTheGapBetweenQuietAndLoud() {
        val quiet = Dynamics.compressorGain(0.01f)
        val loud = Dynamics.compressorGain(0.9f)
        // Quiet dialogue gets make-up gain; loud passages are pulled down relative to it.
        assertTrue(quiet > 1f)
        assertTrue(loud < quiet)
        val d = Dynamics(48_000, 0, night = true)
        var out = 0f
        repeat(48_000) { val f = floatArrayOf(0.9f); d.frame(f, 1); out = f[0] }
        assertTrue("loud level after a second: $out", out < 0.9f)
    }

    @Test
    fun surroundDownmixKeepsDialogueInBothSidesAndCannotClip() {
        val m = StereoDownmix.coefficients(6)!!
        assertEquals(12, m.size)
        // Centre channel (row 2) feeds left and right equally; LFE (row 3) is dropped.
        assertEquals(m[4], m[5], 0f)
        assertEquals(0f, m[6], 0f)
        val leftSum = (0 until 6).sumOf { m[it * 2].toDouble() }
        assertTrue(leftSum <= 1.0001)
    }

    @Test
    fun everyChannelCountFromOneToEightHasAMixThatCannotClip() {
        // Media3 stops playback when a channel count has no matrix (AC-3 3/2, AAC 5.0, quad, 6.1...).
        for (n in 1..8) {
            val m = StereoDownmix.coefficients(n)
            assertTrue("no mix for $n channels", m != null)
            assertEquals(n * 2, m!!.size)
            for (side in 0..1) assertTrue((0 until n).sumOf { m[it * 2 + side].toDouble() } <= 1.0001)
            // Left and right get the same total, so the picture of the sound stays centred.
            assertEquals((0 until n).sumOf { m[it * 2].toDouble() }, (0 until n).sumOf { m[it * 2 + 1].toDouble() }, 1e-4)
        }
        assertEquals(null, StereoDownmix.coefficients(9))
    }
}
