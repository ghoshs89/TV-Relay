package dev.relay.tv.data.smb

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.relay.tv.data.Jsons
import dev.relay.tv.data.replaceText
import dev.relay.tv.sync.Base64Lite
import kotlinx.serialization.Serializable
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One authenticated record per destination. Only the opaque ID is visible outside the ciphertext. */
internal class SmbCredentialStore(private val root: File,
    private val testConnection: (SmbTarget) -> Unit = { SmbClient.test(it) },
    private val key: () -> SecretKey = ::deviceKey) {
    @Serializable
    private class Record(val target: SmbTarget, val validated: Boolean)

    companion object {
        private const val ALIAS = "dev.relay.tv.smb.v1"
        fun validId(id: String) = id.length == 36 && runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

        @Synchronized private fun deviceKey(): SecretKey {
            val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (keys.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(spec)
                generateKey()
            }
        }
    }

    private fun file(id: String): File {
        require(validId(id))
        return root.resolve("$id.enc")
    }

    fun ids(): List<String> = root.listFiles().orEmpty().filter { it.extension == "enc" }
        .map { it.nameWithoutExtension }.filter(::validId)

    private fun write(id: String, record: Record) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == 12)
        cipher.updateAAD(id.toByteArray())
        val plain = Jsons.json.encodeToString(Record.serializer(), record).toByteArray()
        try {
            replaceText(file(id), Base64Lite.encode(cipher.iv + cipher.doFinal(plain)))
        } finally { plain.fill(0) }
    }

    @Synchronized private fun read(id: String): Record = smbOperation {
        val bytes = requireNotNull(Base64Lite.decode(file(id).readText()))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(id.toByteArray())
        val plain = cipher.doFinal(bytes, 12, bytes.size - 12)
        try { Jsons.json.decodeFromString(Record.serializer(), plain.decodeToString()) }
        finally { plain.fill(0) }
    }

    fun validated(id: String): SmbTarget? = read(id).takeIf { it.validated }?.target

    data class Summary(val id: String, val label: String, val validated: Boolean, val damaged: Boolean = false)

    fun load(id: String) = read(id).target

    @Synchronized fun listSummaries(): List<Summary> = ids().sorted().map { id ->
        try {
            val record = read(id)
            Summary(id, record.target.label, record.validated)
        } catch (_: SmbFailure) {
            Summary(id, "Unreadable connection", false, damaged = true)
        }
    }

    fun save(target: SmbTarget, id: String? = null): String {
        testConnection(target)
        return synchronized(this) {
            val key = id ?: UUID.randomUUID().toString()
            if (id != null && !file(id).isFile) throw SmbFailure(SmbError.CONFLICT)
            smbOperation { write(key, Record(target, true)) }
            key
        }
    }

    @Synchronized fun delete(id: String) {
        if (file(id).exists() && !file(id).delete()) throw SmbFailure(SmbError.IO)
    }

    @Synchronized fun export(): List<SmbTarget> = ids().mapNotNull {
        try { read(it).target } catch (_: SmbFailure) { null }
    }

    // Import never overwrites or activates a local target. Validation requires explicit local action.
    @Synchronized fun restore(targets: List<SmbTarget>): List<String> {
        val created = mutableListOf<String>()
        try {
            for (target in targets) {
                val id = UUID.randomUUID().toString()
                write(id, Record(target, false))
                created += id
            }
            return created
        } catch (e: Exception) {
            created.forEach { file(it).delete() }
            throw SmbFailure(SmbError.IO)
        }
    }
}
