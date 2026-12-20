package dev.relay.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleAttachmentTest {
    @Test fun rebuildsOnlyTheCurrentItemAtTheSamePosition() {
        val queue = mutableListOf("first", "current", "next")
        var seek: Pair<Int, Long>? = null
        SubtitleAttachment.reload(1, "with subs", 41500L, queue::add, { queue.removeAt(it) }) { i, p -> seek = i to p }
        assertEquals(listOf("first", "with subs", "next"), queue)
        assertEquals(1 to 41500L, seek)
    }

    @Test fun rememberedOffCannotOverrideAnExplicitChoiceForThisEpisode() {
        assertTrue(SubtitleAttachment.keepSelection("ep:1", "ep:1", true))
        assertFalse(SubtitleAttachment.keepSelection("ep:2", "ep:1", true))
        assertFalse(SubtitleAttachment.keepSelection("ep:1", "ep:1", false))
    }

    @Test fun media3MergedSidecarUsesChildIndexOne() {
        val id = "relay-550e8400-e29b-41d4-a716-446655440000"
        assertEquals(SubtitleAttachment.Action.SELECT, SubtitleAttachment.action(id, "1:$id", false, true))
        assertEquals(SubtitleAttachment.Action.CONFIRM, SubtitleAttachment.action(id, "1:$id", true, true))
        assertEquals(SubtitleAttachment.Action.WAIT, SubtitleAttachment.action(id, "0:$id", true, true))
        assertEquals(SubtitleAttachment.Action.WAIT, SubtitleAttachment.action(id, "1:old-$id", true, true))
        assertEquals(SubtitleAttachment.Action.WAIT, SubtitleAttachment.action(id, null, true, true))
    }

    @Test fun embeddedTrackOrBufferingCannotConfirmSelection() {
        assertEquals(SubtitleAttachment.Action.WAIT, SubtitleAttachment.action("new", "embedded", true, true))
        assertEquals(SubtitleAttachment.Action.SELECT, SubtitleAttachment.action("new", "new", false, true))
        assertEquals(SubtitleAttachment.Action.WAIT, SubtitleAttachment.action("new", "new", true, false))
        assertEquals(SubtitleAttachment.Action.CONFIRM, SubtitleAttachment.action("new", "new", true, true))
    }
}
