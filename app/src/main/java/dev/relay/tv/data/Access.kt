package dev.relay.tv.data

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * What the current profile may play. Every way into playback (lists, number keys, reminders,
 * Continue watching, catch-up, start on last channel) goes through [admit], so a restriction
 * can't be skipped by reaching a title some other way.
 *
 * When [restrict] is on, anything whose category is adult, or can't be identified, is blocked.
 * On a kids profile [kidsAge] adds the age gate (see [KidsAge]): a title or channel passes only when
 * the youngest age it suits ([titleAge], [channelAge]) is at most the child's age. A kids profile
 * without a year of birth ([KidsAge.BLOCKED]) is allowed nothing.
 */
class Restrictions(
    val restrict: Boolean,
    private val adultCats: Set<String>,
    private val channelCat: (Int) -> String?,
    private val movieCat: (Int) -> String?,
    private val seriesCat: (Int) -> String?,
    /** Null when not a kids profile; [KidsAge.BLOCKED] when its year of birth is not set. */
    val kidsAge: Int? = null,
    private val titleAge: (tv: Boolean, id: Int) -> Int? = { _, _ -> null },
    private val channelAge: (Int) -> Int? = { null },
) {
    fun allowsCategory(categoryId: String?): Boolean = !restrict || (categoryId != null && categoryId !in adultCats)

    /** True on a kids profile whose year of birth is not set: nothing may be shown or played. */
    val kidsBlocked: Boolean get() = kidsAge == KidsAge.BLOCKED

    private fun ageOk(minAge: Int?): Boolean {
        val age = kidsAge ?: return true
        if (age < 0) return false
        return minAge != null && minAge <= age
    }

    /** A film (tv = false) or series this profile may see: its category and, on a kids profile, its age. */
    fun allowsTitle(tv: Boolean, id: Int): Boolean {
        val cat = if (tv) seriesCat(id) else movieCat(id)
        if (!allowsCategory(cat)) return false
        return kidsAge == null || ageOk(titleAge(tv, id))
    }

    /**
     * Why [allowsTitle] refuses a title, for the log and the message on screen; null when it is allowed.
     */
    fun whyNot(tv: Boolean, id: Int): String? {
        val cat = if (tv) seriesCat(id) else movieCat(id)
        if (cat == null && restrict) return "not in the library any more"
        if (!allowsCategory(cat)) return "adult category"
        val age = kidsAge ?: return null
        if (age < 0) return "no year of birth set for this profile"
        val min = titleAge(tv, id) ?: return "no age rating, and not approved by a parent"
        return if (min > age) "suits $min and up" else null
    }

    /** A channel this profile may see. */
    fun allowsChannel(id: Int): Boolean {
        if (!allowsCategory(channelCat(id))) return false
        return kidsAge == null || ageOk(channelAge(id))
    }

    fun allows(item: PlayItem): Boolean {
        if (!restrict && kidsAge == null) return true
        return when (item.kind) {
            "live", "catchup" -> item.streamId.toIntOrNull()?.let(::allowsChannel) == true
            "movie" -> item.streamId.toIntOrNull()?.let { allowsTitle(false, it) } == true
            "episode" -> item.seriesId?.let { allowsTitle(true, it) } == true
            else -> false
        }
    }

    /**
     * The request with blocked items removed, still pointing at the chosen item; null when the
     * chosen item itself is blocked.
     */
    fun admit(req: PlayRequest): PlayRequest? {
        val chosen = req.items.getOrNull(req.index) ?: return null
        if (!allows(chosen)) return null
        // A vetted list was already filtered with [allowsChannel] by the caller (Playback.live).
        if ((!restrict && kidsAge == null) || req.vetted) return req
        val kept = req.items.filter(::allows)
        val index = kept.indexOf(chosen).coerceAtLeast(0)
        // Fallback versions of a channel must pass too.
        val clean = kept.map { item ->
            if (item.alternates.isEmpty()) item
            else item.copy(alternates = item.alternates.filter { a -> a.toIntOrNull()?.let(::allowsChannel) == true })
        }
        return req.copy(items = clean, index = index)
    }

    /**
     * Stream ids to try when a channel fails: its other versions, in the order given, minus any
     * this profile can't see (a kids profile must never fall back into an adult category).
     */
    fun fallbackIds(channelId: Int, versions: List<Channel>): List<String> =
        versions.filter { it.id != channelId && allowsCategory(it.categoryId) && (kidsAge == null || ageOk(channelAge(it.id))) }.map { it.id.toString() }

    /** Channel-number lookup across the whole catalog, skipping channels this profile can't see. */
    fun findByNumber(channels: List<Channel>, num: Int): Channel? =
        channels.firstOrNull { it.num == num && allowsCategory(it.categoryId) && (kidsAge == null || ageOk(channelAge(it.id))) }

    companion object {
        val NONE = Restrictions(false, emptySet(), { null }, { null }, { null })
    }
}

/** A parent approval applies to one picker visit and the PIN that was checked then. */
data class ProfileSwitchLock(val profileId: String, val parentPin: String) {
    companion object {
        fun forProfile(profile: Profile?, parentPin: String?): ProfileSwitchLock? =
            if (profile?.kids == true && !parentPin.isNullOrEmpty()) ProfileSwitchLock(profile.id, parentPin) else null
    }
}

/**
 * Parent PIN, stored as a salted hash. [verify] accepts both the legacy `salt:sha256` format (kept
 * on write so screens still on 1.0.135 in a synced household can verify it) and `v2$iter$salt$dk`
 * PBKDF2-HMAC-SHA256 hashes.
 */
object ParentPin {
    private const val V2_PREFIX = "v2\$"
    private const val V2_ITERATIONS = 60_000

    fun hash(pin: String, salt: String = newSalt()): String = "$salt:${sha256("$salt:$pin")}"

    fun hashV2(pin: String, salt: String = newSalt(), iterations: Int = V2_ITERATIONS): String =
        "${V2_PREFIX}${iterations}\$${salt}\$${pbkdf2(pin, salt, iterations)}"

    fun verify(pin: String, stored: String?): Boolean {
        if (stored.isNullOrEmpty() || pin.isEmpty()) return false
        if (stored.startsWith(V2_PREFIX)) {
            val parts = stored.removePrefix(V2_PREFIX).split('$')
            if (parts.size != 3) return false
            val iter = parts[0].toIntOrNull()?.takeIf { it in 1_000..500_000 } ?: return false
            val salt = parts[1]
            val expected = parts[2]
            if (salt.isEmpty() || expected.isEmpty()) return false
            val actual = pbkdf2(pin, salt, iter)
            return MessageDigest.isEqual(actual.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))
        }
        val salt = stored.substringBefore(':', "")
        if (salt.isEmpty()) return false
        return MessageDigest.isEqual(hash(pin, salt).toByteArray(Charsets.UTF_8), stored.toByteArray(Charsets.UTF_8))
    }

    fun isValid(pin: String) = pin.length in 4..8 && pin.all(Char::isDigit)

    private fun newSalt(): String {
        val b = ByteArray(12)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun pbkdf2(pin: String, salt: String, iterations: Int): String {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt.toByteArray(Charsets.UTF_8), iterations, 256)
        val bytes = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
