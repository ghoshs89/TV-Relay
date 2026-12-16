package dev.relay.tv.data

/** What is known about one server since this start of the app. Times are [HostHealth]'s clock. */
data class HostStatus(
    val host: String,
    val lastOkAt: Long?,
    val lastOkMs: Long?,
    val lastFailAt: Long?,
    val lastError: String?,
    val coolingUntil: Long?,
)

/**
 * Which servers answered and which failed, in memory only (a fresh start forgets it). A server that
 * fails is tried last for [COOL_MS] unless it answers again. Fed by API calls only: one channel not
 * playing says little about a whole server. Pure, so it is unit tested on a computer.
 */
class HostHealth(val clock: () -> Long) {
    private val map = HashMap<String, HostStatus>()

    @Synchronized
    fun answered(host: String, ms: Long) {
        val s = map[host] ?: blank(host)
        map[host] = s.copy(lastOkAt = clock(), lastOkMs = ms, coolingUntil = null)
    }

    @Synchronized
    fun failed(host: String, error: Throwable?) {
        val now = clock()
        val s = map[host] ?: blank(host)
        map[host] = s.copy(lastFailAt = now, lastError = describe(error), coolingUntil = now + COOL_MS)
    }

    @Synchronized
    fun coolingUntil(): Map<String, Long> =
        map.values.mapNotNull { s -> s.coolingUntil?.let { s.host to it } }.toMap()

    /** One entry per server in [hosts], in that order, known or not. */
    @Synchronized
    fun snapshot(hosts: List<String>): List<HostStatus> = hosts.map { map[it] ?: blank(it) }

    @Synchronized
    fun forget() = map.clear()

    private fun blank(host: String) = HostStatus(host, null, null, null, null, null)

    companion object {
        const val COOL_MS = 10 * 60_000L

        /** How far a request got before it failed. */
        const val CONNECTING = 0
        const val STATUS = 1
        const val BODY = 2

        /** Requests about one channel or title; a provider often answers these with an error or nothing at all. */
        internal val ITEM_ACTIONS = setOf("get_short_epg", "get_simple_data_table", "get_vod_info", "get_series_info")

        /**
         * Whether a failed request says something about the whole server (so it is tried last for a
         * while), or only about what was asked for. Not reaching the server always counts. An error
         * status counts for the login and the big lists, and a 5xx for anything; a 4xx for one channel's
         * guide or one title's details does not. A reply that arrived but could not be read never counts.
         */
        fun isServerFailure(action: String?, stage: Int, httpCode: Int): Boolean = when (stage) {
            CONNECTING -> true
            STATUS -> httpCode >= 500 || action !in ITEM_ACTIONS
            else -> false
        }

        /** A short reason for the log and Settings: the exception's message, cut to one line. */
        fun describe(e: Throwable?): String {
            if (e == null) return "failed"
            val m = (e.message ?: e.javaClass.simpleName).lineSequence().first().trim()
            return if (m.length > 60) m.take(59) + "…" else m
        }
    }
}

/**
 * Stops asking for one kind of per-item request (a channel's guide, a title's details) for a while once it has
 * failed on every server [TRIP_AFTER] times in a row. A provider that refuses every guide request otherwise cost two
 * failing requests per channel, for hours. One failure never trips it: a single missing title answers 404 too.
 * Keyed by [scope] (the provider: its servers and user name) and the action, so another provider is never held up;
 * [clear] forgets everything (a refresh asked for by hand). Pure, so it is unit tested on a computer.
 */
class ActionBreaker(
    private val clock: () -> Long,
    /** Told once when an action is paused and once when the pause ends (for the log). */
    private val onChange: (String) -> Unit = {},
) {
    private class State(var failures: Int = 0, var until: Long = 0L)

    private val states = HashMap<String, State>()

    private fun key(scope: String, action: String) = "$scope\u0000$action"

    /** When asking again is allowed, or null when it is allowed now. */
    @Synchronized
    fun pausedUntil(scope: String, action: String): Long? {
        val s = states[key(scope, action)] ?: return null
        if (s.until > clock()) return s.until
        if (s.until != 0L) {
            // The pause is over: the next request is a fresh try, and one more failure pauses again.
            s.until = 0L
            s.failures = TRIP_AFTER - 1
            onChange("$action: pause over, asking the servers again")
        }
        return null
    }

    /** Every server failed this request. True when that has just paused the action. */
    @Synchronized
    fun everyServerFailed(scope: String, action: String): Boolean {
        val s = states.getOrPut(key(scope, action)) { State() }
        s.failures++
        if (s.failures < TRIP_AFTER) return false
        s.until = clock() + PAUSE_MS
        onChange("$action failed on every server $TRIP_AFTER times in a row; not asking again for ${PAUSE_MS / 60_000} min")
        return true
    }

    @Synchronized
    fun answered(scope: String, action: String) {
        states.remove(key(scope, action))
    }

    @Synchronized
    fun clear() {
        val now = clock()
        val paused = states.filterValues { it.until > now }.keys.map { it.substringAfter('\u0000') }.distinct()
        states.clear()
        if (paused.isNotEmpty()) onChange("${paused.joinToString()}: pause cleared, asking the servers again")
    }

    companion object {
        const val TRIP_AFTER = 3
        const val PAUSE_MS = 5 * 60_000L
    }
}

