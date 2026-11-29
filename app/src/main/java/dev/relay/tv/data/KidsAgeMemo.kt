package dev.relay.tv.data

import java.util.HashMap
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
    class Stamp(val facts: Int, val approvals: Set<String>, val movies: Map<Int, Movie>, val series: Map<Int, Series>) {
        fun sameAs(o: Stamp) = facts == o.facts && approvals === o.approvals && movies === o.movies && series === o.series
    }

    private val movies = HashMap<Int, Int>()
    private val series = HashMap<Int, Int>()
    private val facts = AtomicInteger()
    private val lock = Any()
    private var current: Stamp? = null

    /** A certificate, genres or approval-relevant fact arrived: answers worked out before may be out of date. */
    fun factsChanged() {
        facts.incrementAndGet()
    }

    val factsVersion: Int get() = facts.get()

    fun get(tv: Boolean, id: Int, stamp: Stamp, judge: (Stamp) -> Int?): Int? {
        val map = if (tv) series else movies
        val generation = synchronized(lock) {
            val active = current?.takeIf { it.sameAs(stamp) } ?: stamp.also {
                movies.clear()
                series.clear()
                current = it
            }
            map[id]?.let { return if (it == NONE) null else it }
            active
        }
        val age = judge(stamp)
        synchronized(lock) {
            if (current === generation && factsVersion == stamp.facts) map[id] = age ?: NONE
        }
        return age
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
        val cached = info()
        val cert = KidsAge.preferredCertificate(meta?.cert, cached?.certification)
        if (cert == meta?.cert) {
            return Facts(cert, meta?.genres?.ifEmpty { cached?.genres.orEmpty() } ?: cached?.genres.orEmpty(), saved = false)
        }
        val saved = learned.put(key, cert = cert, genres = cached?.genres.orEmpty())
        // A metadata worker may have committed stronger evidence while the cache was read.
        val result = learned.get(key)
        return Facts(result?.cert, result?.genres.orEmpty(), saved)
    }
}
