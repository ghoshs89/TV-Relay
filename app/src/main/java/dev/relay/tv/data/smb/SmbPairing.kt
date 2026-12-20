package dev.relay.tv.data.smb

import dev.relay.tv.companion.CompanionServer
import dev.relay.tv.data.Jsons
import dev.relay.tv.sync.PairAgreement
import dev.relay.tv.sync.PairGate
import kotlinx.serialization.Serializable

/** Only the opaque sealed envelope crosses the pairing transport. This is deliberately
 * separate from both SourceCredentials and password-protected backup payloads. */
internal object SmbPairing {
    @Serializable private class Envelope(val smbFolderV1: SmbTarget)

    fun fits(bytes: ByteArray) = bytes.size in 1..CompanionServer.PAIR_MAX_BODY

    fun seal(agreement: PairAgreement, target: SmbTarget): ByteArray? {
        SmbClient.resolveLan(target.host)
        val plain = Jsons.json.encodeToString(Envelope.serializer(), Envelope(target)).encodeToByteArray()
        return try { agreement.seal(plain).takeIf(::fits) } finally { plain.fill(0) }
    }

    fun open(gate: PairGate, sealed: ByteArray): SmbTarget? {
        if (!fits(sealed)) return null
        val plain = gate.openPayload(sealed) ?: return null
        return try {
            val target = Jsons.json.decodeFromString(Envelope.serializer(), plain.decodeToString()).smbFolderV1
            SmbClient.resolveLan(target.host)
            target
        } catch (_: Exception) {
            null
        } finally { plain.fill(0) }
    }
}
