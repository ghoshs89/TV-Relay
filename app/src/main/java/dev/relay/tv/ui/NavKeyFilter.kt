package dev.relay.tv.ui

import android.view.KeyEvent

/**
 * Sorts remote keys by what they mean for navigation. Only [Kind.NAVIGATION], [Kind.CONFIRM] and
 * [Kind.BACK] count as the viewer moving on, which cancels a pending focus restore; volume, mute, power
 * and media keys ([Kind.IGNORED_SYSTEM]) never do, so turning the volume down while a screen opens no
 * longer leaves focus nowhere.
 */
object NavKeyFilter {
    enum class Kind { NAVIGATION, CONFIRM, BACK, IGNORED_SYSTEM, OTHER }

    fun classify(keyCode: Int): Kind = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_UP_LEFT, KeyEvent.KEYCODE_DPAD_UP_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN_LEFT,
        KeyEvent.KEYCODE_DPAD_DOWN_RIGHT, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
        KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
        -> Kind.NAVIGATION
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_MENU,
        -> Kind.CONFIRM
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> Kind.BACK
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE,
        KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP, KeyEvent.KEYCODE_TV_POWER,
        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_HOME,
        KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_TV_INPUT, KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_INFO,
        KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_ASSIST, KeyEvent.KEYCODE_VOICE_ASSIST,
        -> Kind.IGNORED_SYSTEM
        else -> Kind.OTHER
    }

    /** True when the key press is the viewer moving through the screens. */
    fun movesNavigation(keyCode: Int): Boolean = when (classify(keyCode)) {
        Kind.NAVIGATION, Kind.CONFIRM, Kind.BACK -> true
        // Letters and digits typed with a keyboard move the cursor, not focus: they don't cancel restores either.
        Kind.IGNORED_SYSTEM, Kind.OTHER -> false
    }
}
