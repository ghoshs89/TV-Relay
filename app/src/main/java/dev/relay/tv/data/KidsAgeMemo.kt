package dev.relay.tv.data

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Remembers the youngest age each film and series suits ([Catalog.titleMinAge]), so the kids rows, which
 * all read the same Recently added list, judge each title once instead of once per row.
 *
 * Every input that can change an answer is part of a [Stamp]: learned title facts ([factsChanged]), the
 * profile's approvals and the library itself. A different stamp empties the memo, and an answer worked out
 * under an older stamp is never kept, so a remembered answer can't let in a title a parent has since
 * un-approved (the check stays fail-closed).
 */
class KidsAgeMemo {
    /** The inputs besides the title, compared by identity: the sets and maps are replaced, never changed. */
    class Stamp(val facts: Int, val approvals: Set<String>, val movies: Any, val series: Any) {
        fun sameAs(o: Stamp) = facts == o.facts && approvals === o.approvals && movies === o.movies && series === o.series
    }

    private val movies = ConcurrentHashMap<Int, Int>()
    private val series = ConcurrentHashMap<Int, Int>()
    private val facts = AtomicInteger()
    private val lock = Any()
    @Volatile private var current: Stamp? = null

    /** A certificate, genres or approval-relevant fact arrived: answers worked out before may be out of date. */
    fun factsChanged() {
        facts.incrementAndGet()
    }

    val factsVersion: Int get() = facts.get()

    fun get(tv: Boolean, id: Int, stamp: Stamp, judge: () -> Int?): Int? {
        val now = sync(stamp)
        val map = if (tv) series else movies
        map[id]?.let { return if (it == NONE) null else it }
        val age = judge()
        synchronized(lock) { if (current === now) map[id] = age ?: NONE }
        return age
    }

    private fun sync(stamp: Stamp): Stamp {
        current?.let { if (it.sameAs(stamp)) return it }
        synchronized(lock) {
            current?.let { if (it.sameAs(stamp)) return it }
            movies.clear(); series.clear()
            current = stamp
            return stamp
        }
    }

    private companion object {
        const val NONE = -1000
    }
}

/**
 * The certificate and genres a title is judged by for a kids profile: what was saved with the title, else
 * what TMDB's memory cache holds. That cache trims itself, so a certificate found only there is saved with
 * the title at once. Otherwise a title a row offered a child could stop opening moments later.
 */
object TitleCert {
    data class Facts(val cert: String?, val genres: List<String>, val saved: Boolean)

    fun read(key: String, learned: LearnedMeta, info: () -> Tmdb.Info?): Facts {
        val meta = learned.get(key)
        if (meta?.cert != null) return Facts(meta.cert, meta.genres, saved = false)
        val i = info()
        val genres = meta?.genres?.takeIf { it.isNotEmpty() } ?: i?.genres.orEmpty()
        val cert = i?.certification?.takeIf { it.isNotBlank() }
        val saved = cert != null && learned.put(key, cert = cert, genres = i.genres)
        return Facts(cert, genres, saved)
    }
}
