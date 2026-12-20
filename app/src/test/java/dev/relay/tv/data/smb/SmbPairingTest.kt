package dev.relay.tv.data.smb

import dev.relay.tv.companion.CompanionServer
import dev.relay.tv.data.Jsons
import dev.relay.tv.sync.PairGate
import dev.relay.tv.sync.PairSession
import org.junit.Assert.*
import org.junit.Test

class SmbPairingTest {
    private val gate = PairGate()
    private val phone = PairSession.create()
    private val reply = gate.hello(phone.publicText)!!
    private val pair = phone.agree(reply.replyPublicKey)!!
    private val target = SmbTarget("192.168.1.23", "Video", "member", "password-value", "DOMAIN", "Kids", true)

    @Test fun sealedEnvelopeRoundTripsOnlyWithMatchingPair() {
        assertEquals(pair.code, reply.code)
        val sealed = SmbPairing.seal(pair, target)!!
        assertFalse(sealed.decodeToString().contains(target.password))
        assertNull(SmbPairing.open(PairGate(), sealed))
        assertEquals(target, SmbPairing.open(gate, sealed))
        assertNull(SmbPairing.open(gate, pair.seal("{}".toByteArray())))
    }

    @Test fun enforcesLimitAfterSealing() {
        assertTrue(SmbPairing.fits(ByteArray(CompanionServer.PAIR_MAX_BODY)))
        assertFalse(SmbPairing.fits(ByteArray(CompanionServer.PAIR_MAX_BODY + 1)))
        val big = "\u0001".repeat(1024)
        // Repeated data compresses below the limit even if the JSON is larger than 16 KB.
        assertNotNull(SmbPairing.seal(pair, target.copy(password = big, domain = big, username = big)))
        val oversize = pair.seal(kotlin.random.Random(17).nextBytes(18 * 1024))
        assertFalse(SmbPairing.fits(oversize))
        assertNull(SmbPairing.open(gate, oversize))
    }

    @Test fun bothEndpointsRejectOffLanAndMalformedOffers() {
        for (host in listOf("127.0.0.1", "8.8.8.8", "::1")) {
            val bad = target.copy(host = host)
            assertThrows(SmbFailure::class.java) { SmbPairing.seal(pair, bad) }
            val raw = Jsons.json.encodeToString(SmbTarget.serializer(), bad)
            assertNull(SmbPairing.open(gate, pair.seal("""{"smbFolderV1":$raw}""".toByteArray())))
        }
        assertNull(SmbPairing.open(gate, pair.seal("""{"smbFolderV1":{}}""".toByteArray())))
    }
}
