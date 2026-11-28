package dev.relay.tv.data

import kotlinx.serialization.Serializable

/**
 * One profile's Trakt sign-in, kept in the store and (with sync on) in the encrypted household sync
 * file as a `trakt:<profile>` record, so signing in once covers every screen. Trakt's refresh tokens
 * work once: if two screens renewed at the same moment, one would be locked out. So exactly one screen,
 * [renewer], renews; the others only use [access]. [gen] goes up with every renewal, and the record
 * with the higher one is the current sign-in.
 */
@Serializable
data class TraktLink(
    val access: String,
    val refresh: String,
    /** When Trakt made the token, and how long it lasts, in seconds. */
    val createdAt: Long,
    val expiresIn: Long,
    val username: String = "",
    val gen: Long = 0,
    /** The screen (sync device id) that renews this sign-in. */
    val renewer: String = "",
)

object TraktLinks {
    const val DAY_SEC = 86_400L

    /** Three quarters of the token's life have passed: time to renew. */
    fun due(link: TraktLink, nowSec: Long): Boolean = nowSec >= link.createdAt + link.expiresIn * 3 / 4

    fun expired(link: TraktLink, nowSec: Long): Boolean = nowSec >= link.createdAt + link.expiresIn - 60

    /**
     * Whether this screen ([deviceId]) may renew now. The named renewer always may once it is due. Another
     * screen takes over only when the renewer hasn't been seen by sync for a day (or half the token's life,
     * whichever is shorter), so a screen that is simply switched off doesn't leave everyone signed out.
     */
    fun mayRenew(link: TraktLink, deviceId: String, nowSec: Long, renewerSeenSec: Long?): Boolean {
        if (!due(link, nowSec)) return false
        if (link.renewer.isEmpty() || link.renewer == deviceId) return true
        val quiet = minOf(DAY_SEC, (link.expiresIn / 2).coerceAtLeast(3_600L))
        return renewerSeenSec == null || nowSec - renewerSeenSec > quiet
    }

    /** A new sign-in on this screen, which becomes the renewer. */
    fun signedIn(old: TraktLink?, tokens: Trakt.Tokens, username: String, deviceId: String): TraktLink =
        TraktLink(tokens.access, tokens.refresh, tokens.createdAt, tokens.expiresIn, username, (old?.gen ?: 0) + 1, deviceId)

    /** After a renewal by this screen. */
    fun renewed(old: TraktLink, tokens: Trakt.Tokens, deviceId: String): TraktLink =
        old.copy(
            access = tokens.access, refresh = tokens.refresh, createdAt = tokens.createdAt, expiresIn = tokens.expiresIn,
            gen = old.gen + 1, renewer = deviceId,
        )

    /** The current one of two records for the same profile. */
    fun newer(a: TraktLink?, b: TraktLink?): TraktLink? = when {
        a == null -> b
        b == null -> a
        b.gen != a.gen -> if (b.gen > a.gen) b else a
        else -> if (b.createdAt > a.createdAt) b else a
    }
}
