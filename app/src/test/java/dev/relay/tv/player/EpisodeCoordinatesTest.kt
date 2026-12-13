package dev.relay.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpisodeCoordinatesTest {
    @Test fun exactCoordinatesComeFromTheLabelPrefix() {
        assertEquals(3 to 4, episodeCoordinates("S3 E4 · The Signal"))
        assertEquals(0 to 12, episodeCoordinates("S0 E12"))
        assertNull(episodeCoordinates("Previously: S3 E4"))
        assertNull(episodeCoordinates("S3 E4bonus"))
        assertNull(episodeCoordinates(null))
    }
}
