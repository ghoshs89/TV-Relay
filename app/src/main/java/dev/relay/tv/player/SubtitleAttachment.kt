package dev.relay.tv.player

/** Media3 can update a same-URI item in place without creating the new subtitle source.
 * Inserting its replacement first keeps the playlist nonempty, including a one-film queue.
 */
internal object SubtitleAttachment {
    fun <T> reload(
        index: Int, replacement: T, position: Long, insert: (Int, T) -> Unit,
        remove: (Int) -> Unit, seek: (Int, Long) -> Unit,
    ) {
        insert(index + 1, replacement)
        remove(index)
        seek(index, position.coerceAtLeast(0))
    }

    fun keepSelection(itemKey: String?, selectedKey: String?, active: Boolean): Boolean =
        active && itemKey != null && itemKey == selectedKey

    enum class Action { WAIT, SELECT, CONFIRM }

    fun action(id: String, trackId: String?, selected: Boolean, ready: Boolean): Action = when {
        id != trackId -> Action.WAIT
        !selected -> Action.SELECT
        ready -> Action.CONFIRM
        else -> Action.WAIT
    }
}
