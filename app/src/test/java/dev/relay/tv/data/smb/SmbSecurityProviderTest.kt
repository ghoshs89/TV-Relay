package dev.relay.tv.data.smb

import com.hierynomus.security.SecurityException
import com.hierynomus.security.jce.JceSecurityProvider
import org.junit.Assert.*
import org.junit.Test

class SmbSecurityProviderTest {
    // RFC 4493 section 4, AES-128-CMAC examples 1 through 4.
    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val key = hex("2b7e151628aed2a6abf7158809cf4f3c")
    private val message = hex(
        "6bc1bee22e409f96e93d7e117393172a" + "ae2d8a571e03ac9c9eb76fac45af8e51" +
            "30c81c46a35ce411e5fbc1191a0a52ef" + "f69f2445df4f9b17ad2b417be66c3710",
    )

    private fun verify(size: Int, tag: String) {
        val expected = hex(tag)
        val data = message.copyOf(size)
        val mac = AesCmac()
        mac.init(key)
        mac.update(data)
        assertArrayEquals(expected, mac.doFinal())
        data.forEach { mac.update(it) }
        assertArrayEquals(expected, mac.doFinal())
        for (split in 0..size) {
            mac.update(data, 0, split)
            mac.update(data, split, 0)
            if (split < size) {
                mac.update(data[split])
                mac.update(data, split + 1, size - split - 1)
            }
            assertArrayEquals("split=$split", expected, mac.doFinal())
        }
        mac.update(message)
        mac.reset()
        mac.update(data)
        assertArrayEquals(expected, mac.doFinal())
    }

    @Test fun empty() = verify(0, "bb1d6929e95937287fa37d129b756746")
    @Test fun oneBlock() = verify(16, "070a16b46b4d4144f79bdd9dd04a287c")
    @Test fun partialFinalBlock() = verify(40, "dfa66747de9ae63030ca32611497c827")
    @Test fun fourBlocks() = verify(64, "51f0bebf7e3b9d92fc49741779363cfe")

    @Test fun prefersNativeCmacAndDoesNotReplaceOtherAlgorithms() {
        val provider = SmbSecurityProvider()
        val native = runCatching { JceSecurityProvider().getMac("AesCmac") }.getOrNull()
        val mac = provider.getMac("AesCmac")
        if (native == null) assertTrue(mac is AesCmac) else assertEquals(native.javaClass, mac.javaClass)
        mac.init(key)
        mac.update(message)
        assertArrayEquals(hex("51f0bebf7e3b9d92fc49741779363cfe"), mac.doFinal())
        assertEquals(JceSecurityProvider().getMac("HMACSHA256").javaClass, provider.getMac("HMACSHA256").javaClass)
        assertThrows(SecurityException::class.java) { provider.getMac("nonexistent-mac") }
    }
}
