package dev.relay.tv.data.smb

import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMBApiException
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class SmbClientTest {
    private fun ip(s: String) = InetAddress.getByName(s)

    @Test fun onlyPrivateAndLocallyRoutedCgnat() {
        val nets = listOf(ip("100.88.1.4").address to 24)
        for (s in listOf("10.0.0.2", "172.31.1.1", "192.168.7.1", "fd00::2", "fc12::3", "100.88.1.8"))
            assertTrue(s, SmbClient.allowed(ip(s), nets))
        for (s in listOf("100.88.2.8", "127.0.0.1", "::1", "0.0.0.0", "::", "169.254.1.1", "fe80::1",
            "172.32.1.1", "8.8.8.8", "224.1.1.1", "ff02::1", "2001:db8::1"))
            assertFalse(s, SmbClient.allowed(ip(s), nets))
        assertFalse(SmbClient.allowed(ip("100.88.1.8"), emptyList()))
    }

    @Test fun configAndNegotiatedPolicy() {
        val cfg = SmbClient.config(ip("192.168.1.1"))
        assertTrue(cfg.securityProvider is SmbSecurityProvider)
        assertEquals(256 * 1024, cfg.readBufferSize)
        assertEquals(128 * 1024, cfg.writeBufferSize)
        assertTrue(cfg.isSigningRequired && cfg.isSigningEnabled && !cfg.isEncryptData && !cfg.isDfsEnabled)
        assertEquals(setOf("SMB_3_1_1", "SMB_3_0_2", "SMB_3_0", "SMB_2_1"), cfg.supportedDialects.map { it.name }.toSet())
        val signed = SmbClient.Security(SMB2Dialect.SMB_2_1, true, false)
        SmbClient.checkSecurity(signed, false)
        assertThrows(SmbFailure::class.java) { SmbClient.checkSecurity(signed, true) }
        assertThrows(SmbFailure::class.java) { SmbClient.checkSecurity(signed.copy(signingRequired = false), false) }
        SmbClient.checkSecurity(SmbClient.Security(SMB2Dialect.SMB_3_1_1, false, true), true)
        assertThrows(IllegalArgumentException::class.java) { SmbTarget("server", "share", "Guest", "") }
    }

    @Test fun onlyNewFolderComponentsAreOpenedRelativeToLockedParent() {
        assertEquals(listOf("TV", "TV\\Saved"), SmbClient.folderPaths("", "TV/Saved"))
        assertEquals(listOf("TV\\Saved\\Relay", "TV\\Saved\\Relay\\Movies"),
            SmbClient.folderPaths("TV/Saved", "Relay/Movies"))
        assertEquals(listOf("Relay", "Relay\\Movies"), SmbClient.folderPaths("", "Relay/Movies"))
        assertTrue(SmbClient.folderPaths("TV/Saved", "").isEmpty())
        assertThrows(SmbFailure::class.java) { SmbClient.folderPaths("TV/Saved", "Relay/../Other") }
        assertThrows(SmbFailure::class.java) { SmbClient.folderPaths("TV/..", "Relay") }
    }

    @Test fun encryptionIsExplicitAndSetupDenialSuggestsSecuritySettings() {
        assertTrue(SmbClient.config(ip("10.0.0.2"), true).isEncryptData)
        val t = SmbTarget("nas", "media", "user", "password")
        val error = assertThrows(SmbFailure::class.java) {
            SmbClient.securityStep(t) { throw SMBApiException(0xc0000022L, null, "private", null) }
        }
        assertEquals(SmbError.SECURITY, error.category)
    }

    @Test fun missingPlatformAlgorithmHasAnActionableCategory() {
        val error = IllegalStateException(java.security.NoSuchAlgorithmException("AesCmac"))
        assertEquals(SmbError.UNSUPPORTED_CRYPTO, classifySmb(error))
        assertTrue(dev.relay.tv.ui.smbExplanation(error).contains("AES-CMAC"))
    }

    @Test fun classificationDoesNotExposeServerMessages() {
        assertEquals(SmbError.OFFLINE, classifySmb(java.net.ConnectException()))
        for ((code, expected) in mapOf(0xc000006dL to SmbError.AUTH, 0xc0000022L to SmbError.DENIED,
            0xc000007fL to SmbError.SPACE, 0xc0000044L to SmbError.SPACE)) {
            val failure = assertThrows(SmbFailure::class.java) { smbOperation { throw SMBApiException(code, null, "private", null) } }
            assertEquals(expected, failure.category)
            assertNull(failure.cause)
            assertFalse(failure.toString().contains("private"))
        }
    }
}
