package dev.relay.tv.data

import kotlinx.serialization.Serializable
import dev.relay.tv.data.smb.SmbTarget
import java.security.SecureRandom
import dev.relay.tv.sync.Base64Lite
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
class SourceCredentials(
    val tmdb: String? = null,
    val ratings: String? = null,
    val torbox: String? = null,
    val addons: List<String>? = null,
    val xmltvUrl: String? = null,
) {
    companion object {
        internal fun fitsPairingRequest(sealed: ByteArray) =
            sealed.size <= dev.relay.tv.companion.CompanionServer.PAIR_MAX_BODY
    }

    fun isEmpty(): Boolean = tmdb == null && ratings == null && torbox == null && addons == null && xmltvUrl == null

    fun applyTo(settings: Settings, replaceAddons: Boolean): Settings {
        val combined = when {
            addons == null -> settings.addonUrls
            replaceAddons -> addons
            else -> settings.addonUrls + addons
        }
        val deduped = AddonUrls.dedupe(combined, settings.disabledAddonIds)
        require(deduped.urls.size <= AddonClient.MAX_ADDONS) { "Too many add-ons. Remove an add-on on this device first." }
        return settings.copy(
            tmdbKey = tmdb ?: settings.tmdbKey,
            ratingsKey = ratings ?: settings.ratingsKey,
            torboxKey = torbox ?: settings.torboxKey,
            addonUrls = deduped.urls,
            disabledAddonIds = deduped.disabledIds,
            xmltvUrl = xmltvUrl ?: settings.xmltvUrl,
        )
    }

    fun checked(): SourceCredentials {
        fun key(raw: String?): String? = raw?.trim()?.also {
            require(it.isNotEmpty() && it.length <= 4096 && it.none(Char::isISOControl))
        }
        val urls = addons?.also { require(it.size <= AddonClient.MAX_ADDONS) }?.map {
            require(it.length <= 8192)
            requireNotNull(AddonInstallIntent.parse(it)).baseUrl
        }?.distinct()
        val epg = xmltvUrl?.trim()?.also {
            require(it.isNotEmpty() && it.length <= 8192 && it.none(Char::isISOControl))
            require(it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true))
        }
        return SourceCredentials(key(tmdb), key(ratings), key(torbox), urls, epg)
    }
}

@Serializable
internal class ProtectedBackup(
    val backup: String, val credentials: SourceCredentials, val smb: List<SmbTarget> = emptyList(),
)

internal object BackupProtection {
    private const val HEADER = "RELAY-BACKUP-3"
    private const val ITERATIONS = 600_000
    private const val SALT_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val MAX_CHARS = 48 * 1024 * 1024
    private val random = SecureRandom()

    fun isProtected(text: String): Boolean = text.startsWith(HEADER)

    fun encrypt(backup: String, credentials: SourceCredentials, password: CharArray, smb: List<SmbTarget> = emptyList()): String {
        require(password.size in 8..256) { "Choose a password with 8 to 256 characters." }
        val payload = Jsons.json.encodeToString(ProtectedBackup.serializer(), ProtectedBackup(backup, credentials.checked(), smb))
        val salt = ByteArray(SALT_SIZE).also(random::nextBytes)
        val nonce = ByteArray(NONCE_SIZE).also(random::nextBytes)
        val sealed = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce).doFinal(payload.toByteArray())
        return "$HEADER\n" + Base64Lite.encode(salt + nonce + sealed)
    }

    fun decrypt(text: String, password: CharArray): ProtectedBackup {
        try {
            require(text.startsWith("$HEADER\n") && text.length <= MAX_CHARS && password.size in 1..256)
            val blob = requireNotNull(Base64Lite.decode(text.substringAfter('\n')))
            require(blob.size >= SALT_SIZE + NONCE_SIZE + 16)
            val salt = blob.copyOfRange(0, SALT_SIZE)
            val nonce = blob.copyOfRange(SALT_SIZE, SALT_SIZE + NONCE_SIZE)
            val plain = cipher(Cipher.DECRYPT_MODE, password, salt, nonce)
                .doFinal(blob, SALT_SIZE + NONCE_SIZE, blob.size - SALT_SIZE - NONCE_SIZE)
            try {
                val payload = Jsons.json.decodeFromString(ProtectedBackup.serializer(), plain.decodeToString())
                Backups.decode(payload.backup)
                return ProtectedBackup(payload.backup, payload.credentials.checked(), payload.smb)
            } finally {
                plain.fill(0)
            }
        } catch (_: Exception) {
            throw BackupException("The password is incorrect or the encrypted backup is damaged.")
        }
    }

    private fun cipher(mode: Int, password: CharArray, salt: ByteArray, nonce: ByteArray): Cipher {
        // Android's platform PBKDF2-HMAC-SHA256 is available from API 26.
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        try {
            val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try {
                return Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                    updateAAD(HEADER.toByteArray())
                }
            } finally {
                key.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }
}
