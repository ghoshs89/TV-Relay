package dev.relay.tv.data

/** One way to add a channel to, or take it off, a profile's favourites, used by Live TV and the player. */
object Favourites {
    /** Toggles the channel; true when it is a favourite afterwards. */
    fun toggleChannel(store: Store, pid: String, id: Int, name: String, logo: String?): Boolean {
        val was = store.isFav(pid, "live", id)
        store.toggleFav(pid, FavItem("live", id, name, logo))
        return !was
    }

    fun message(added: Boolean): String = if (added) "Added to Favourites" else "Removed from Favourites"

    /** The label of a favourite button: a filled star when the channel is one. */
    fun buttonLabel(fav: Boolean): String = if (fav) "★  Favourite" else "☆  Favourite"
}
