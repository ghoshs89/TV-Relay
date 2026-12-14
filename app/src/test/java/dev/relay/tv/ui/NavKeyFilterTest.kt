package dev.relay.tv.ui

import android.view.KeyEvent
import dev.relay.tv.ui.NavKeyFilter.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavKeyFilterTest {
    @Test
    fun volumeMuteAndMediaKeysNeverCountAsNavigation() {
        for (code in listOf(
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_MUTE, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_INFO,
        )) {
            assertEquals(KeyEvent.keyCodeToString(code), Kind.IGNORED_SYSTEM, NavKeyFilter.classify(code))
            assertFalse(NavKeyFilter.movesNavigation(code))
        }
    }

    @Test
    fun directionsOkAndBackDo() {
        assertEquals(Kind.NAVIGATION, NavKeyFilter.classify(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(Kind.NAVIGATION, NavKeyFilter.classify(KeyEvent.KEYCODE_CHANNEL_UP))
        assertEquals(Kind.CONFIRM, NavKeyFilter.classify(KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(Kind.CONFIRM, NavKeyFilter.classify(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(Kind.BACK, NavKeyFilter.classify(KeyEvent.KEYCODE_BACK))
        for (code in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK)) {
            assertTrue(NavKeyFilter.movesNavigation(code))
        }
    }

    @Test
    fun typingIsNotNavigation() {
        assertEquals(Kind.OTHER, NavKeyFilter.classify(KeyEvent.KEYCODE_A))
        assertFalse(NavKeyFilter.movesNavigation(KeyEvent.KEYCODE_5))
    }
}
