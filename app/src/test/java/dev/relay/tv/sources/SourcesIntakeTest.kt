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

    @Test fun secretsAreMaskedStrippedAndDeviceLocal() {
        val url = "https://addon.example/ab12cd34ef56gh78ij90"
        val masked = SourceSecrets.of(listOf(url))
        assertTrue(url in masked)
        assertTrue("ab12cd34ef56gh78ij90" in masked)
        SourceSecrets.remember("https://cdn.example/one-time-link")
        assertTrue("https://cdn.example/one-time-link" in SourceSecrets.of(emptyList()))
        val stripped = Backups.stripSettings(Settings(torboxKey = "k", addonUrls = listOf(url)))
        assertEquals("", stripped.torboxKey)
        assertEquals(emptyList<String>(), stripped.addonUrls)
        assertTrue("torboxKey" in SettingsSplit.PER_SCREEN && "addonUrls" in SettingsSplit.PER_SCREEN)
    }

    @Test fun addingAddonAppendsByDefaultAndGuardsConfigurePages() = runBlocking {
        val first = "https://addon-one.example/secret111111"
        val second = "https://aiostreams.elfhosted.com/stremio/secret222222/manifest.json"
        var saved: List<String>? = null
        val r = SourcesIntake.process(
            SourcesForm(
                addons = "https://aiostreams.elfhosted.com/stremio/configure\n$second",
                existingAddons = listOf(first),
            ),
            checkTorbox = okAccount,
            checkAddon = { SourcesIntake.AddonCheck.Ok("AIOStreams") },
            apply = { _, a -> saved = a },
        )
        assertTrue(r.changed)
        assertEquals(listOf(first, "https://aiostreams.elfhosted.com/stremio/secret222222"), saved)
        assertTrue(r.lines.any { it.contains("setup page") })
        assertTrue(r.lines.any { it.contains("AIOStreams · aiostreams.elfhosted.com") })
    }

    @Test fun singleAddonRemovalAndStremioMergeWorkCleanly() = runBlocking {
        val a = "https://one.example/cfg1"
        val b = "https://two.example/cfg2"
        var saved: List<String>? = null
        val rm = SourcesIntake.process(
            SourcesForm(existingAddons = listOf(a, b), removeAddonIndex = 0),
            checkTorbox = okAccount,
            checkAddon = { SourcesIntake.AddonCheck.Ok("x") },
            apply = { _, addons -> saved = addons },
        )
        assertTrue(rm.changed)
        assertEquals(listOf(b), saved)

        val merged = SourcesIntake.mergeImported(
            existingAddons = listOf(b),
            imported = listOf(
                dev.relay.tv.data.StremioImport.ImportedAddon("Two", b, "two.example"),
                dev.relay.tv.data.StremioImport.ImportedAddon("Duck", "https://duck.example/cfg3", "duck.example"),
            ),
            checkAddon = { SourcesIntake.AddonCheck.Ok("Duck") },
            apply = { saved = it },
        )
        assertTrue(merged.changed)
        assertEquals(listOf(b, "https://duck.example/cfg3"), saved)
    }

    @Test fun manualAddAndStremioImportAccountForTenAddonLimit() = runBlocking {
        val ten = (1..10).map { "https://addon-$it.example/cfg$it" }
        var manualApplied = false
        val fullManual = SourcesIntake.process(
            SourcesForm(addons = "https://extra.example/cfg11/manifest.json", existingAddons = ten),
            checkTorbox = okAccount,
            checkAddon = { SourcesIntake.AddonCheck.Ok("Extra") },
            apply = { _, _ -> manualApplied = true },
        )
        assertFalse(manualApplied)
        assertFalse(fullManual.changed)
        assertTrue(fullManual.lines.single().contains("limit of 10"))

        var importApplied = false
        val fullImport = SourcesIntake.mergeImported(
            existingAddons = ten,
            imported = listOf(dev.relay.tv.data.StremioImport.ImportedAddon("Extra", "https://extra.example/cfg11", "extra.example")),
            checkAddon = { SourcesIntake.AddonCheck.Ok("Extra") },
            apply = { importApplied = true },
        )
        assertFalse(importApplied)
        assertFalse(fullImport.changed)
        assertTrue(fullImport.lines.single().contains("limit of 10"))

        // With 9 existing slots, adding 2 keeps only the first and accurately lists 1 saved + 1 skipped.
        var partialSaved: List<String>? = null
        val nine = ten.take(9)
        val partialImport = SourcesIntake.mergeImported(
            existingAddons = nine,
            imported = listOf(
                dev.relay.tv.data.StremioImport.ImportedAddon("Slot10", "https://slot10.example/cfg", "slot10.example"),
                dev.relay.tv.data.StremioImport.ImportedAddon("Slot11", "https://slot11.example/cfg", "slot11.example"),
            ),
            checkAddon = { SourcesIntake.AddonCheck.Ok("Added") },
            apply = { partialSaved = it },
        )
        assertTrue(partialImport.changed)
        assertEquals(10, partialSaved?.size)
        assertTrue(partialImport.lines.any { it.startsWith("Imported:") && it.contains("slot10.example") })
        assertTrue(partialImport.lines.any { it.startsWith("Skipped") && it.contains("limit of 10") })

        val emptyNuvio = SourcesIntake.mergeImported(
            existingAddons = emptyList(),
            imported = emptyList(),
            checkAddon = { SourcesIntake.AddonCheck.Ok("Any") },
            apply = {},
            sourceName = "Nuvio",
        )
        assertFalse(emptyNuvio.changed)
        assertTrue(emptyNuvio.lines.single().contains("Nuvio account"))
    }
}
