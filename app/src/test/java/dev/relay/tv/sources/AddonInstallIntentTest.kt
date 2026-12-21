package dev.relay.tv.sources

import dev.relay.tv.data.AddonInstallIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonInstallIntentTest {

    @Test
    fun parsesPublicHttpsAndStremioSchemes() {
        val https = AddonInstallIntent.parse("https://addon.example.com/abc/manifest.json?foo=bar")
        assertNotNull(https)
        assertEquals("https://addon.example.com/abc?foo=bar", https!!.baseUrl)
        assertEquals("addon.example.com", https.host)
        assertFalse(https.isLan)

        val stremio = AddonInstallIntent.parse("stremio://torrentio.strem.fun/torbox=xyz/manifest.json")
        assertNotNull(stremio)
        assertEquals("https://torrentio.strem.fun/torbox=xyz", stremio!!.baseUrl)
        assertEquals("torrentio.strem.fun", stremio.host)
        assertFalse(stremio.isLan)
    }

    @Test
    fun parsesLanHttpAndStremioLanAsIsLanTrue() {
        val lanHttp = AddonInstallIntent.parse("http://192.168.1.42:7000/manifest.json")
        assertNotNull(lanHttp)
        assertEquals("http://192.168.1.42:7000", lanHttp!!.baseUrl)
        assertEquals("192.168.1.42", lanHttp.host)
        assertTrue(lanHttp.isLan)

        val lanStremio = AddonInstallIntent.parse("stremio://192.168.1.42:7000/manifest.json")
        assertNotNull(lanStremio)
        assertEquals("http://192.168.1.42:7000", lanStremio!!.baseUrl)
        assertTrue(lanStremio.isLan)

        val dotLocal = AddonInstallIntent.parse("http://nas.local:11470/manifest.json")
        assertNotNull(dotLocal)
        assertTrue(dotLocal!!.isLan)
    }

    @Test
    fun rejectsLoopbackLinkLocalPublicHttpAndConfigurePages() {
        assertNull(AddonInstallIntent.parse(null))
        assertNull(AddonInstallIntent.parse("   "))
        assertNull(AddonInstallIntent.parse("ftp://addon.example/manifest.json"))
        assertNull(AddonInstallIntent.parse("http://addon.example/manifest.json"))
        assertNull(AddonInstallIntent.parse("https://127.0.0.1:7000/manifest.json"))
        assertNull(AddonInstallIntent.parse("http://localhost:7000/manifest.json"))
        assertNull(AddonInstallIntent.parse("stremio://[::1]:7000/manifest.json"))
        assertNull(AddonInstallIntent.parse("https://169.254.169.254/manifest.json"))
        assertNull(AddonInstallIntent.parse("https://aiostreams.elfhosted.com/stremio/configure"))
        assertNull(AddonInstallIntent.parse("stremio://aiostreams.elfhosted.com/configure"))
        assertNull(AddonInstallIntent.parse("https://duck-tools.pages.dev/"))
    }
}
