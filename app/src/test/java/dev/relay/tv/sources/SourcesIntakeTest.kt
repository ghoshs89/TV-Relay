package dev.relay.tv.sources

import dev.relay.tv.data.Backups
import dev.relay.tv.data.Settings
import dev.relay.tv.data.SettingsSplit
import dev.relay.tv.data.SourceSecrets
import dev.relay.tv.data.SourcesForm
import dev.relay.tv.data.SourcesIntake
import dev.relay.tv.data.TorBoxClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcesIntakeTest {
    private val okAccount: suspend (String) -> TorBoxClient.Result<TorBoxClient.Account> = { TorBoxClient.Result.Ok(TorBoxClient.Account(2)) }

    @Test fun keyIsCheckedAndSavedAndLinesNeverShowSecrets() = runBlocking {
        var saved: Pair<String?, List<String>?>? = null
        val secretAddon = "https://addon.example/ab12cd34ef56gh78ij90/manifest.json"
        val r = SourcesIntake.process(
            SourcesForm(torbox = "  \"tb-key-1234\" ", addons = "$secretAddon\nhttp://evil.example/x\nnot a url"),
            checkTorbox = okAccount,
            checkAddon = { SourcesIntake.AddonCheck.Ok("Example") },
            apply = { k, a -> saved = k to a },
        )
        assertTrue(r.changed)
        assertEquals("tb-key-1234", saved!!.first)
        assertEquals(listOf("https://addon.example/ab12cd34ef56gh78ij90"), saved!!.second)
        val text = r.lines.joinToString("\n")
        assertTrue(text.contains("Pro plan"))
        assertTrue(text.contains("Example · addon.example"))
        assertFalse(text.contains("tb-key-1234"))
        assertFalse(text.contains("ab12cd34ef56gh78ij90"))
    }

    @Test fun aRejectedKeyIsNotSaved() = runBlocking {
        var applied = false
        val r = SourcesIntake.process(
            SourcesForm(torbox = "bad"),
            checkTorbox = { TorBoxClient.Result.Err(TorBoxClient.Failure.BadKey) },
            checkAddon = { SourcesIntake.AddonCheck.Ok("x") },
            apply = { _, _ -> applied = true },
        )
        assertFalse(applied)
        assertFalse(r.changed)
        assertTrue(r.lines.single().startsWith("TorBox didn't accept"))
    }

    @Test fun removingClearsBoth() = runBlocking {
        var saved: Pair<String?, List<String>?>? = null
        SourcesIntake.process(SourcesForm(removeTorbox = true, removeAddons = true), okAccount, { SourcesIntake.AddonCheck.Ok("x") }) { k, a -> saved = k to a }
        assertEquals("" to emptyList<String>(), saved)
    }

    @Test fun secretsAreMaskedStrippedAndShared() {
        val url = "https://addon.example/ab12cd34ef56gh78ij90"
        val masked = SourceSecrets.of(listOf(url))
        assertTrue(url in masked)
        assertTrue("ab12cd34ef56gh78ij90" in masked)
        SourceSecrets.remember("https://cdn.example/one-time-link")
        assertTrue("https://cdn.example/one-time-link" in SourceSecrets.of(emptyList()))
        val stripped = Backups.stripSettings(Settings(torboxKey = "k", addonUrls = listOf(url)))
        assertEquals("", stripped.torboxKey)
        assertEquals(emptyList<String>(), stripped.addonUrls)
        assertTrue("torboxKey" in SettingsSplit.SHARED && "addonUrls" in SettingsSplit.SHARED)
    }
}
