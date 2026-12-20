package dev.relay.tv.ui

import dev.relay.tv.data.Download
import dev.relay.tv.data.DownloadPlaces
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadStatusTest {
    @Test fun pausedTransfersExplainWhichDriveActionIsNeeded() {
        val item = Download("movie:1", "movie", "Film", streamId = "1", ext = "mp4",
            state = Download.PAUSED, error = DownloadPlaces.NOT_CONNECTED)
        assertTrue(downloadStatus(item).contains(DownloadPlaces.NOT_CONNECTED))
        assertTrue(downloadStatus(item.copy(state = Download.FAILED, error = "No space")).contains("No space"))
    }
}
