package dev.relay.tv.ui

import dev.relay.tv.data.Episode
import dev.relay.tv.data.Jsons
import dev.relay.tv.data.Recommendations
import dev.relay.tv.data.TitleRef
import dev.relay.tv.data.UpNext
import kotlinx.serialization.Serializable

/**
 * The last Watch next rows of a profile, kept between starts so Home's first frame already has them (and their
 * keys): working them out again takes seconds, and rows that arrived late used to push the rows under them
 * down, focused card included. Titles are kept as ids and looked up in the library again on the way back, so a
 * title the provider dropped, or one this profile may no longer see, simply isn't shown. Ids only mean something
 * on the provider they came from, so each save names its provider ([providerKey]) and rows saved for another
 * one are never read back. Pure, so it is tested on a computer.
 */
object WatchNextCache {
    @Serializable data class Ref(val tv: Boolean, val id: Int)
    @Serializable data class Pick(val ref: Ref, val reason: String, val score: Double)
    @Serializable data class Because(val seed: Ref, val weight: Double, val at: Long, val fromMyList: Boolean, val picks: List<Pick>)
    @Serializable data class Ep(
        val id: String, val season: Int, val number: Int, val title: String, val ext: String,
        val plot: String? = null, val image: String? = null, val durationSecs: Int? = null,
    )
    @Serializable data class Next(val seriesId: Int, val episode: Ep, val after: Long)
    @Serializable data class Saved(
        /** [providerKey] of the account the ids belong to. Missing in saves from before it was added: not read. */
        val provider: String = "",
        val forYou: List<Pick> = emptyList(),
        val because: List<Because> = emptyList(),
        val upNext: List<Next> = emptyList(),
        val kidsByAge: Map<String, List<Ref>> = emptyMap(),
    )

    /**
     * Which provider (servers and user name) ids belong to, as a hash, so no server name is written out. The same
     * servers in another order, or written differently, are the same provider. Empty without an account.
     */
    fun providerKey(hosts: List<String>?, username: String?): String {
        if (hosts.isNullOrEmpty() || username == null) return ""
        val norm = hosts.map { it.trim().lowercase().removeSuffix("/") }.distinct().sorted()
        val text = (listOf(username) + norm).joinToString("\n")
        return java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .take(12).joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
    }

    /** The rows worth keeping, or null when there are none (nothing is saved, and nothing is reserved on Home). */
    fun encode(state: Suggestions.State, provider: String): String? {
        val r = state.rows
        if (r.forYou.isEmpty() && r.because.isEmpty() && state.upNext.isEmpty() && state.kidsByAge.isEmpty()) return null
        fun ref(t: TitleRef) = Ref(t.tv, t.id)
        fun pick(p: Recommendations.Pick) = Pick(ref(p.title), p.reason, p.score)
        val saved = Saved(
            provider = provider,
            forYou = r.forYou.map(::pick),
            because = r.because.map { (seed, picks) -> Because(ref(seed.title), seed.weight, seed.at, seed.fromMyList, picks.map(::pick)) },
            upNext = state.upNext.map { u ->
                val e = u.episode
                Next(u.seriesId, Ep(e.id, e.season, e.number, e.title, e.ext, e.plot, e.image, e.durationSecs), u.after)
            },
            kidsByAge = state.kidsByAge.mapValues { (_, list) -> list.map(::ref) },
        )
        return Jsons.json.encodeToString(Saved.serializer(), saved)
    }

    /**
     * Rows from [text] as the library has them now: [lookup] finds a title (null drops it) and [allowed] says
     * whether this profile may see it. A seed that is gone drops its "Because you watched" row. Null when the
     * text can't be read, was saved for another provider than [provider], or nothing in it is left.
     */
    fun decode(
        text: String,
        provider: String,
        stamp: String,
        lookup: (tv: Boolean, id: Int) -> TitleRef?,
        allowed: (TitleRef) -> Boolean,
        seriesExists: (Int) -> Boolean,
    ): Suggestions.State? {
        val saved = runCatching { Jsons.json.decodeFromString(Saved.serializer(), text) }.getOrNull() ?: return null
        // The same id is another title on another server: rows from a provider this screen no longer uses are dropped.
        if (provider.isEmpty() || saved.provider != provider) return null
        fun title(r: Ref) = lookup(r.tv, r.id)?.takeIf(allowed)
        fun pick(p: Pick) = title(p.ref)?.let { Recommendations.Pick(it, p.reason, p.score) }
        val forYou = saved.forYou.mapNotNull(::pick)
        val because = saved.because.mapNotNull { b ->
            val seed = title(b.seed) ?: return@mapNotNull null
            val picks = b.picks.mapNotNull(::pick)
            if (picks.isEmpty()) null else Recommendations.Seed(seed, b.weight, b.at, b.fromMyList) to picks
        }
        val upNext = saved.upNext.filter { seriesExists(it.seriesId) && lookup(true, it.seriesId)?.let(allowed) == true }.take(UpNext.LIMIT).map { n ->
            val e = n.episode
            UpNext.Item(n.seriesId, Episode(e.id, e.season, e.number, e.title, e.ext, e.plot, e.image, e.durationSecs), n.after)
        }
        val kids = saved.kidsByAge.mapValues { (_, refs) -> refs.mapNotNull(::title) }.filterValues { it.isNotEmpty() }
        if (forYou.isEmpty() && because.isEmpty() && upNext.isEmpty() && kids.isEmpty()) return null
        return Suggestions.State(stamp, upNext, Recommendations.Rows(forYou, because), kids)
    }
}

/** The generation changes even on sign-out followed by signing back in to the same account. */
internal class EpisodeCache(private val capacity: Int = 32, private val provider: () -> String) {
    private val entries = LinkedHashMap<Int, Pair<Long, List<Episode>>>(capacity, 0.75f, true)
    private var owner = ""
    private var generation = 0L

    @Synchronized fun token(): Long {
        val current = provider()
        if (owner != current) {
            clear()
            owner = current
        }
        return generation
    }

    @Synchronized fun get(id: Int, fresh: Boolean = false): List<Episode>? {
        token()
        val entry = entries[id] ?: return null
        return entry.second.takeIf { !fresh || System.currentTimeMillis() - entry.first < 12 * 3_600_000L }
    }

    @Synchronized fun put(ticket: Long, id: Int, episodes: List<Episode>): Boolean {
        if (ticket != token() || owner.isEmpty() || episodes.isEmpty()) return false
        entries[id] = System.currentTimeMillis() to episodes
        while (entries.size > capacity) entries.remove(entries.keys.first())
        return true
    }

    @Synchronized fun trim() {
        while (entries.size > 4) entries.remove(entries.keys.first())
    }

    @Synchronized fun clear() {
        generation++
        entries.clear()
    }
}
