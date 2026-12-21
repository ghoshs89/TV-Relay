package dev.relay.tv.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.companion.QrCode
import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.AddonMeta
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.NuvioImport
import dev.relay.tv.data.SourcesForm
import dev.relay.tv.data.SourcesIntake
import dev.relay.tv.data.StremioCatalogRailProvider
import dev.relay.tv.data.StremioImport
import dev.relay.tv.data.TorBoxClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private enum class TorBoxSubDialog { SIGN_IN, ADD_ADDON, IMPORT_STREMIO, IMPORT_NUVIO }

private enum class AddonSection(val title: String) {
    STREAMS("Stream add-ons"),
    CATALOGS("Catalog & recommendation add-ons"),
    SUBTITLES("Subtitle add-ons"),
    UNCHECKED("Unchecked / other"),
}

private data class AddonRowItem(
    val idx: Int,
    val base: String,
    val id: String,
    val host: String,
    val meta: AddonMeta?,
    val isDisabled: Boolean,
    val section: AddonSection,
)

private const val ADDON_META_STALE_MS = 24L * 3_600_000L

private fun classifyAddonSection(meta: AddonMeta?): AddonSection {
    if (meta == null) return AddonSection.UNCHECKED
    val hasStreams = "stream" in meta.resources || (meta.resources.isEmpty() && meta.compatibilityNote != "Subtitles only" && meta.compatibilityNote != "Catalogs only" && meta.lastOkAt > 0L)
    val hasCatalogs = "catalog" in meta.resources && meta.catalogs.isNotEmpty()
    val hasSubtitles = "subtitles" in meta.resources
    return when {
        hasStreams -> AddonSection.STREAMS
        hasCatalogs -> AddonSection.CATALOGS
        hasSubtitles -> AddonSection.SUBTITLES
        else -> AddonSection.UNCHECKED
    }
}

/**
 * Unified "Sources & add-ons" dialog in Settings: TorBox status card, add-on action bar, sectioned add-on lists
 * (Streams, Catalogs & recommendations, Subtitles with built-in OpenSubtitles v3 note, Unchecked/other),
 * background auto-probing for missing/stale metadata, and guarded remove actions.
 * Keys and full add-on URLs are never shown or logged.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TorBoxDialog(onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val store = app.store
    store.version.intValue
    val s = store.settings
    val ctx = LocalContext.current
    var sub by remember { mutableStateOf<TorBoxSubDialog?>(null) }
    var plan by remember { mutableStateOf<String?>(null) }
    var probe by remember { mutableStateOf<List<String>?>(null) }
    var probing by remember { mutableStateOf(false) }
    var refreshingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var refreshingAll by remember { mutableStateOf(false) }
    var confirmRemoveItem by remember { mutableStateOf<AddonRowItem?>(null) }
    var confirmRemoveAll by remember { mutableStateOf(false) }
    var confirmRemoveTorbox by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun probeOne(base: String) {
        val id = AddonClient.addonIdentity(base)
        val host = AddonClient.displayName("", base).removePrefix(" · ")
        refreshingIds = refreshingIds + id
        try {
            val now = System.currentTimeMillis()
            when (val check = app.addons.manifest(base)) {
                is AddonClient.ManifestCheck.Ok -> {
                    check.meta?.let { store.setAddonMeta(id, it) }
                }
                is AddonClient.ManifestCheck.Rejected -> {
                    val prev = store.addonMeta()[id]
                    store.setAddonMeta(
                        id,
                        (prev ?: AddonMeta(id = id, name = host)).copy(
                            lastCheckedAt = now,
                            lastError = AddonClient.safeError(check.reason),
                        ),
                    )
                }
            }
        } finally {
            refreshingIds = refreshingIds - id
        }
    }

    suspend fun probeBatch(urls: List<String>) {
        if (urls.isEmpty()) return
        val gate = Semaphore(3)
        coroutineScope {
            urls.map { base ->
                async {
                    gate.withPermit { probeOne(base) }
                }
            }.awaitAll()
        }
    }

    LaunchedEffect(s.torboxKey) {
        plan = null
        if (s.torboxKey.isNotBlank()) {
            plan = when (val r = app.torbox.account(s.torboxKey)) {
                is TorBoxClient.Result.Ok -> "${r.value.planName} plan"
                is TorBoxClient.Result.Err -> if (r.failure == TorBoxClient.Failure.BadKey) "The saved key no longer works" else "Couldn't reach TorBox"
            }
        }
    }

    // Load cached metadata immediately on open, and asynchronously probe missing or stale (>24h) entries.
    LaunchedEffect(s.addonUrls) {
        if (s.addonUrls.isEmpty()) return@LaunchedEffect
        val now = System.currentTimeMillis()
        val metas = store.addonMeta()
        val due = s.addonUrls.filter { base ->
            val m = metas[AddonClient.addonIdentity(base)]
            m == null || m.lastCheckedAt <= 0L || (now - m.lastCheckedAt) >= ADDON_META_STALE_MS
        }
        if (due.isNotEmpty()) probeBatch(due)
    }

    when (sub) {
        TorBoxSubDialog.SIGN_IN -> {
            TorBoxSignIn(onDone = { sub = null })
            return
        }
        TorBoxSubDialog.ADD_ADDON -> {
            AddAddonDialog(onDismiss = { sub = null })
            return
        }
        TorBoxSubDialog.IMPORT_STREMIO -> {
            StremioImportDialog(onDismiss = { sub = null })
            return
        }
        TorBoxSubDialog.IMPORT_NUVIO -> {
            NuvioImportDialog(onDismiss = { sub = null })
            return
        }
        null -> Unit
    }

    confirmRemoveTorbox.takeIf { it }?.let {
        TorBoxConfirmDialog(
            title = "Remove TorBox key?",
            body = "Relay will stop searching your TorBox downloads and cached torrents until you connect again.",
            confirmLabel = "Remove TorBox",
            onDismiss = { confirmRemoveTorbox = false },
            onConfirm = {
                confirmRemoveTorbox = false
                store.settings = store.settings.copy(torboxKey = "")
                AppLog.i("Sources", "TorBox key removed")
            },
        )
        return
    }

    confirmRemoveAll.takeIf { it }?.let {
        TorBoxConfirmDialog(
            title = "Remove all add-ons?",
            body = "This removes all ${s.addonUrls.size} configured add-ons from this device.",
            confirmLabel = "Remove all",
            onDismiss = { confirmRemoveAll = false },
            onConfirm = {
                confirmRemoveAll = false
                store.settings = store.settings.copy(addonUrls = emptyList(), disabledAddonIds = emptySet())
                store.pruneAddonMeta(emptySet())
                AppLog.i("Sources", "All add-ons removed")
            },
        )
        return
    }

    confirmRemoveItem?.let { item ->
        val displayTitle = item.meta?.name?.takeIf { it.isNotBlank() } ?: item.host
        TorBoxConfirmDialog(
            title = "Remove add-on?",
            body = "$displayTitle · ${item.host}",
            confirmLabel = "Remove",
            onDismiss = { confirmRemoveItem = null },
            onConfirm = {
                confirmRemoveItem = null
                val updated = store.settings.addonUrls.filterNot { AddonClient.addonIdentity(it) == item.id }
                val keepIds = updated.map { AddonClient.addonIdentity(it) }.toSet()
                store.settings = store.settings.copy(
                    addonUrls = updated,
                    disabledAddonIds = store.settings.disabledAddonIds.intersect(keepIds),
                )
                store.pruneAddonMeta(keepIds)
                AppLog.i("Sources", "Removed add-on · ${item.host}")
            },
        )
        return
    }

    val metas = store.addonMeta()
    val items = s.addonUrls.mapIndexed { idx, base ->
        val id = AddonClient.addonIdentity(base)
        val meta = metas[id]
        val host = AddonClient.displayName("", base).removePrefix(" · ")
        AddonRowItem(
            idx = idx,
            base = base,
            id = id,
            host = host,
            meta = meta,
            isDisabled = id in s.disabledAddonIds,
            section = classifyAddonSection(meta),
        )
    }
    val hostCounts = items.groupingBy { it.host.lowercase() }.eachCount()
    val bySection = items.groupBy { it.section }

    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 680.dp) {
        Text("Sources & add-ons", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Connect TorBox or Stremio add-ons for streams, catalogs, and subtitles. Your IPTV library always works on its own.",
            fontSize = Type.small,
            color = Palette.dim,
        )

        // Dedicated TorBox status card with inline TorBox-only actions.
        Column(
            Modifier
                .fillMaxWidth()
                .background(Palette.surface, RoundedCornerShape(10.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val status = when {
                s.torboxKey.isBlank() -> "Not connected"
                plan == null -> "Signed in · checking…"
                else -> "Signed in · $plan"
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("TorBox", fontSize = Type.body, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Text(
                    status,
                    fontSize = Type.small,
                    color = if (s.torboxKey.isBlank()) Palette.dim else Palette.accent2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    if (s.torboxKey.isBlank()) "Connect TorBox" else "Change key",
                    { sub = TorBoxSubDialog.SIGN_IN },
                    key = "tb:signin",
                    focusRequester = if (s.torboxKey.isBlank()) first else null,
                    primary = s.torboxKey.isBlank(),
                    modifier = Modifier.testTag("torbox_signin_button"),
                )
                if (s.torboxKey.isNotBlank()) {
                    PillButton(
                        "Copy key",
                        { copySensitive(ctx, "TorBox API key", s.torboxKey) },
                        key = "tb:copy_key",
                        modifier = Modifier.testTag("copy_torbox_key_button"),
                    )
                    PillButton(
                        "Remove TorBox",
                        { confirmRemoveTorbox = true },
                        key = "tb:remove",
                        danger = true,
                    )
                }
            }
        }

        // Action bar directly above the sectioned add-on lists.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                "Add manifest URL",
                { sub = TorBoxSubDialog.ADD_ADDON },
                key = "tb:add_addon",
                focusRequester = if (s.torboxKey.isNotBlank()) first else null,
                primary = s.torboxKey.isNotBlank() && s.addonUrls.isEmpty(),
                modifier = Modifier.testTag("add_addon_button"),
            )
            PillButton(
                "Import from Stremio",
                { sub = TorBoxSubDialog.IMPORT_STREMIO },
                key = "tb:import_stremio",
                modifier = Modifier.testTag("import_stremio_button"),
            )
            PillButton(
                "Import from Nuvio",
                { sub = TorBoxSubDialog.IMPORT_NUVIO },
                key = "tb:import_nuvio",
                modifier = Modifier.testTag("import_nuvio_button"),
            )
            if (s.addonUrls.isNotEmpty()) {
                PillButton(
                    if (refreshingAll) "Refreshing…" else "Refresh all",
                    {
                        if (!refreshingAll) {
                            refreshingAll = true
                            scope.launch {
                                try {
                                    probeBatch(store.settings.addonUrls)
                                } finally {
                                    refreshingAll = false
                                }
                            }
                        }
                    },
                    key = "tb:refresh_all",
                )
            }
            if (s.torboxKey.isNotBlank() || s.addonUrls.isNotEmpty()) {
                PillButton(
                    if (probing) "Testing…" else "Test sources",
                    {
                        if (!probing) {
                            probing = true
                            scope.launch {
                                try {
                                    val lines = app.sourcesLookup.probe(
                                        key = s.torboxKey,
                                        addonUrls = s.addonUrls,
                                        disabledAddonIds = s.disabledAddonIds,
                                        addonMetas = store.addonMeta(),
                                        onMeta = { store.setAddonMeta(it.id, it) },
                                    )
                                    lines.forEach { AppLog.i("Sources", "Test: $it") }
                                    probe = lines
                                } finally {
                                    probing = false
                                }
                            }
                        }
                    },
                    key = "tb:test",
                    modifier = Modifier.testTag("test_sources_button"),
                )
            }
        }

        probe?.let { lines ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Palette.surface, RoundedCornerShape(8.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                lines.forEach { Text(it, fontSize = Type.small, color = Palette.dim) }
            }
        }

        // Sectioned add-on lists. Multi-capability manifests appear once under their primary section
        // (Streams > Catalogs > Subtitles > Unchecked) with all capability badges displayed on the card.
        val streamList = bySection[AddonSection.STREAMS].orEmpty()
        val catalogList = bySection[AddonSection.CATALOGS].orEmpty()
        val subtitleList = bySection[AddonSection.SUBTITLES].orEmpty()
        val uncheckedList = bySection[AddonSection.UNCHECKED].orEmpty()

        @Composable
        fun renderCard(item: AddonRowItem) {
            val meta = item.meta
            val title = meta?.name?.takeIf { it.isNotBlank() } ?: item.host
            val version = meta?.version?.takeIf { it.isNotBlank() }?.let { "v$it" }
            val hasStreams = meta != null && ("stream" in meta.resources || (meta.resources.isEmpty() && meta.compatibilityNote != "Subtitles only" && meta.compatibilityNote != "Catalogs only" && meta.lastOkAt > 0L))
            val hasCatalogs = meta != null && "catalog" in meta.resources && meta.catalogs.isNotEmpty()
            val hasSubtitles = meta != null && "subtitles" in meta.resources
            val isChecking = item.id in refreshingIds
            val disambig = if ((hostCounts[item.host.lowercase()] ?: 0) > 1) " ${AddonClient.disambiguator(item.id)}" else ""
            val statusLine = when {
                isChecking -> "Checking…"
                item.isDisabled -> "Disabled"
                meta?.lastError?.isNotBlank() == true -> "Error: ${meta.lastError}"
                meta != null && meta.lastCheckedAt > 0L ->
                    "Checked ${DateUtils.getRelativeTimeSpanString(meta.lastCheckedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}"
                else -> "Not checked yet"
            }
            val browsableCatalogs = meta?.catalogs?.filter { !it.requiresSearch }.orEmpty()

            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Palette.surface, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        buildString {
                            append(title)
                            if (version != null) append(" · $version")
                        },
                        fontSize = Type.body,
                        fontWeight = FontWeight.SemiBold,
                        color = if (item.isDisabled) Palette.dim else Palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (hasStreams) AddonBadge("Streams", Palette.accent)
                    if (hasCatalogs) AddonBadge("Catalogs", Palette.accent2)
                    if (hasSubtitles) AddonBadge("Subtitles", Palette.accent2)
                    if (meta?.configurationRequired == true) AddonBadge("Config required", Palette.danger)
                }
                Text(
                    "${item.host}$disambig · $statusLine",
                    fontSize = Type.caption,
                    color = if (!item.isDisabled && !isChecking && meta?.lastError?.isNotBlank() == true) Palette.danger else Palette.dim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (hasCatalogs && browsableCatalogs.isNotEmpty()) {
                    val catalogNote = if (browsableCatalogs.size > StremioCatalogRailProvider.MAX_RAILS_PER_ADDON) {
                        "Showing ${StremioCatalogRailProvider.MAX_RAILS_PER_ADDON} of ${browsableCatalogs.size} catalogs on Home"
                    } else {
                        val names = browsableCatalogs.mapNotNull { it.name.takeIf(String::isNotBlank) ?: it.id.takeIf(String::isNotBlank) }.take(2).joinToString(", ")
                        "${browsableCatalogs.size} catalog${if (browsableCatalogs.size == 1) "" else "s"}" + if (names.isNotEmpty()) " · $names" else ""
                    }
                    Text(
                        catalogNote,
                        fontSize = Type.caption,
                        color = Palette.dim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        if (item.isDisabled) "Enable" else "Disable",
                        {
                            val cur = store.settings.disabledAddonIds
                            val next = if (item.id in cur) cur - item.id else cur + item.id
                            store.settings = store.settings.copy(disabledAddonIds = next)
                            AppLog.i("Sources", "${if (item.id in cur) "Enabled" else "Disabled"} add-on · ${item.host}")
                        },
                        key = "tb:toggle:${item.id}",
                    )
                    PillButton(
                        if (isChecking) "Refreshing…" else "Refresh",
                        {
                            if (!isChecking) scope.launch { probeOne(item.base) }
                        },
                        key = "tb:refresh:${item.id}",
                    )
                    PillButton(
                        "Remove",
                        { confirmRemoveItem = item },
                        key = "tb:rm:${item.id}",
                        danger = true,
                    )
                }
            }
        }

        if (items.isEmpty()) {
            Text(
                if (s.torboxKey.isBlank()) "No add-ons installed yet."
                else "No add-ons installed yet. Add AIOStreams, Duck-Tools, or import from Stremio or Nuvio.",
                fontSize = Type.small,
                color = Palette.accent2,
            )
        } else {
            if (streamList.isNotEmpty()) {
                Text("${AddonSection.STREAMS.title} (${streamList.size})", fontSize = Type.body, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    streamList.forEach { renderCard(it) }
                }
            }
            if (catalogList.isNotEmpty()) {
                Text("${AddonSection.CATALOGS.title} (${catalogList.size})", fontSize = Type.body, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    catalogList.forEach { renderCard(it) }
                }
            }
        }

        // Subtitle add-ons section always shows the built-in OpenSubtitles v3 status note even with 0 third-party add-ons.
        Text("${AddonSection.SUBTITLES.title} (${subtitleList.size})", fontSize = Type.body, fontWeight = FontWeight.SemiBold, color = Palette.text)
        Text(
            "Built-in OpenSubtitles v3: ${if (s.openSubtitlesV3) "On" else "Off"} (change in Playback & subtitles)",
            fontSize = Type.caption,
            color = Palette.dim,
        )
        if (subtitleList.isNotEmpty()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                subtitleList.forEach { renderCard(it) }
            }
        }

        if (uncheckedList.isNotEmpty()) {
            Text("${AddonSection.UNCHECKED.title} (${uncheckedList.size})", fontSize = Type.body, fontWeight = FontWeight.SemiBold, color = Palette.text)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                uncheckedList.forEach { renderCard(it) }
            }
        }

        // Clean footer separating Remove all add-ons (with confirmation) and Close.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (s.addonUrls.size > 1) {
                PillButton(
                    "Remove all add-ons",
                    { confirmRemoveAll = true },
                    key = "tb:rmaddons",
                    danger = true,
                )
            }
            PillButton("Close", onDismiss, key = "tb:close", modifier = Modifier.testTag("torbox_close_button"))
        }
    }
}

@Composable
private fun AddonBadge(label: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        label,
        fontSize = Type.label,
        color = color,
        modifier = Modifier
            .background(Palette.surface2, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TorBoxConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val cancelFocus = remember { FocusRequester() }
    InitialFocus(cancelFocus)
    TvDialog(onDismiss, width = 520.dp) {
        Text(title, fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(body, fontSize = Type.body, color = Palette.dim)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Cancel", onDismiss, key = "tb:confirm_cancel", focusRequester = cancelFocus)
            PillButton(confirmLabel, onConfirm, key = "tb:confirm_ok", danger = true)
        }
    }
}

/** In-app add-on setup: open AIOStreams or Duck-Tools, copy TorBox key, paste manifest URL, validate and append. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddAddonDialog(onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val store = app.store
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var urlText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<List<String>>(emptyList()) }
    val first = remember { FocusRequester() }
    InitialFocus(first)

    fun submit() {
        if (busy) return
        if (urlText.isBlank()) {
            feedback = listOf("Paste a Stremio manifest.json or stremio:// URL first.")
            return
        }
        busy = true
        feedback = listOf("Checking add-on manifest…")
        scope.launch {
            val capturedMetas = mutableListOf<AddonMeta>()
            val res = SourcesIntake.process(
                form = SourcesForm(addons = urlText, existingAddons = store.settings.addonUrls),
                checkTorbox = { app.torbox.account(it) },
                checkAddon = { base ->
                    when (val m = app.addons.manifest(base)) {
                        is AddonClient.ManifestCheck.Ok -> {
                            m.meta?.let { capturedMetas += it }
                            SourcesIntake.AddonCheck.Ok(m.manifest.name)
                        }
                        is AddonClient.ManifestCheck.Rejected -> SourcesIntake.AddonCheck.Rejected(m.reason)
                    }
                },
                apply = { _, addons ->
                    if (addons != null) {
                        store.settings = store.settings.copy(addonUrls = addons)
                        capturedMetas.forEach { store.setAddonMeta(it.id, it) }
                    }
                },
            )
            feedback = res.lines
            busy = false
            if (res.changed) {
                AppLog.i("Sources", "Add-on added in-app")
                urlText = ""
            }
        }
    }

    TvDialog(onDismiss, width = 640.dp) {
        Text("Add Stremio add-on", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Configure AIOStreams or Duck-Tools with your TorBox API key, copy the generated Install / Manifest URL " +
                "(ending in /manifest.json), and paste it below. Adding keeps your existing add-ons.",
            fontSize = Type.small, color = Palette.dim,
        )

        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (canOpenBrowser(ctx)) {
                PillButton("Open AIOStreams", { openBrowser(ctx, AddonClient.AIOSTREAMS_CONFIGURE_URL) }, key = "addon:open_aio", modifier = Modifier.testTag("open_aiostreams_button"))
                PillButton("Open Duck-Tools", { openBrowser(ctx, AddonClient.DUCK_TOOLS_URL) }, key = "addon:open_duck", modifier = Modifier.testTag("open_ducktools_button"))
            }
            if (store.settings.torboxKey.isNotBlank()) {
                PillButton("Copy TorBox key", { copySensitive(ctx, "TorBox API key", store.settings.torboxKey) }, key = "addon:copy_tb")
            }
        }

        TvTextField(
            value = urlText,
            onValueChange = { urlText = it },
            label = "Add-on manifest.json or stremio:// URL",
            modifier = Modifier.fillMaxWidth().testTag("addon_url_input"),
            focusRequester = first,
            imeAction = ImeAction.Done,
            onDone = { submit() },
        )

        feedback.forEach { Text(it, fontSize = Type.small, color = Palette.accent2) }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(
                if (busy) "Checking…" else "Save add-on",
                { submit() },
                key = "addon:save",
                primary = true,
                modifier = Modifier.testTag("save_addon_button"),
            )
            PillButton(
                "Paste",
                {
                    val pasted = readClipboard(ctx)
                    if (pasted.isNullOrBlank()) Toast.makeText(ctx, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                    else urlText = pasted
                },
                key = "addon:paste",
                modifier = Modifier.testTag("paste_addon_button"),
            )
            PillButton("Back", onDismiss, key = "addon:back")
        }
    }
}

/** One-shot Stremio account add-on import (for Duck-Tools QuickStart or existing Stremio setups). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StremioImportDialog(onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val store = app.store
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var authKey by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<List<String>>(emptyList()) }
    val first = remember { FocusRequester() }
    InitialFocus(first)

    fun runImport() {
        if (busy) return
        busy = true
        feedback = listOf("Signing in to Stremio and reading stream add-ons…")
        val e = email
        val p = password
        val k = authKey
        scope.launch {
            val fetched = if (k.isNotBlank()) app.stremioImport.importWithAuthKey(k)
            else app.stremioImport.importWithLogin(e, p)
            // Immediately clear sensitive credentials from UI state.
            password = ""
            authKey = ""
            when (fetched) {
                is StremioImport.ImportResult.Failed -> {
                    feedback = listOf(fetched.message)
                }
                is StremioImport.ImportResult.Ok -> {
                    val capturedMetas = mutableListOf<AddonMeta>()
                    val merged = SourcesIntake.mergeImported(
                        existingAddons = store.settings.addonUrls,
                        imported = fetched.addons,
                        checkAddon = { base ->
                            when (val m = app.addons.manifest(base)) {
                                is AddonClient.ManifestCheck.Ok -> {
                                    m.meta?.let { capturedMetas += it }
                                    SourcesIntake.AddonCheck.Ok(m.manifest.name)
                                }
                                is AddonClient.ManifestCheck.Rejected -> SourcesIntake.AddonCheck.Rejected(m.reason)
                            }
                        },
                        apply = { updated ->
                            store.settings = store.settings.copy(addonUrls = updated)
                            capturedMetas.forEach { store.setAddonMeta(it.id, it) }
                        },
                    )
                    feedback = merged.lines
                    if (merged.changed) AppLog.i("Sources", "Imported stream add-ons from Stremio")
                }
            }
            busy = false
        }
    }

    TvDialog(onDismiss, width = 640.dp) {
        Text("Import add-ons from Stremio", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Ideal if you used Duck-Tools QuickStart to set up Duck Streams / AIOStreams on your Stremio account. " +
                "Relay fetches your stream add-ons once, logs out immediately, and never saves your Stremio password.",
            fontSize = Type.small, color = Palette.dim,
        )
        TvTextField(
            value = email,
            onValueChange = { email = it },
            label = "Stremio email",
            modifier = Modifier.fillMaxWidth().testTag("stremio_email_input"),
            focusRequester = first,
            imeAction = ImeAction.Next,
        )
        TvTextField(
            value = password,
            onValueChange = { password = it },
            label = "Stremio password",
            password = true,
            modifier = Modifier.fillMaxWidth().testTag("stremio_password_input"),
            imeAction = ImeAction.Next,
        )
        TvTextField(
            value = authKey,
            onValueChange = { authKey = it },
            label = "Or Stremio authKey (for Google/Apple Stremio logins)",
            password = true,
            modifier = Modifier.fillMaxWidth().testTag("stremio_authkey_input"),
            imeAction = ImeAction.Done,
            onDone = { runImport() },
        )

        feedback.forEach { Text(it, fontSize = Type.small, color = Palette.accent2) }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(
                if (busy) "Importing…" else "Import add-ons",
                { runImport() },
                key = "stremio:import",
                primary = true,
                modifier = Modifier.testTag("run_stremio_import_button"),
            )
            PillButton(
                "Paste authKey",
                {
                    val pasted = readClipboard(ctx)
                    if (pasted.isNullOrBlank()) Toast.makeText(ctx, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                    else authKey = pasted
                },
                key = "stremio:paste_key",
            )
            PillButton("Back", onDismiss, key = "stremio:back")
        }
    }
}

/** One-shot Nuvio account add-on import against the official Nuvio backend (`api.nuvio.tv`). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NuvioImportDialog(onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val store = app.store
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingSession by remember { mutableStateOf<NuvioImport.PendingSession?>(null) }
    val first = remember { FocusRequester() }
    InitialFocus(first, pendingSession != null)

    DisposableEffect(Unit) {
        onDispose {
            pendingSession?.let { s ->
                pendingSession = null
                app.appScope.launch { app.nuvioImport.closeSession(s) }
            }
        }
    }

    LaunchedEffect(pendingSession) {
        val s = pendingSession ?: return@LaunchedEffect
        delay(5 * 60_000L)
        if (pendingSession === s) {
            app.nuvioImport.closeSession(s)
            pendingSession = null
            feedback = listOf("Nuvio sign-in session timed out. Sign in again to continue.")
        }
    }

    suspend fun mergeAndFinish(ok: NuvioImport.ImportResult.Ok, skippedLocked: Int = 0) {
        val capturedMetas = mutableListOf<AddonMeta>()
        val merged = SourcesIntake.mergeImported(
            existingAddons = store.settings.addonUrls,
            imported = ok.addons,
            checkAddon = { base ->
                when (val m = app.addons.manifest(base)) {
                    is AddonClient.ManifestCheck.Ok -> {
                        m.meta?.let { capturedMetas += it }
                        SourcesIntake.AddonCheck.Ok(m.manifest.name)
                    }
                    is AddonClient.ManifestCheck.Rejected -> SourcesIntake.AddonCheck.Rejected(m.reason)
                }
            },
            apply = { updated ->
                store.settings = store.settings.copy(addonUrls = updated)
                capturedMetas.forEach { store.setAddonMeta(it.id, it) }
            },
            sourceName = "Nuvio",
        )
        val extra = if (skippedLocked > 0) listOf("$skippedLocked PIN-locked Nuvio profile(s) skipped.") else emptyList()
        feedback = merged.lines + extra
        if (merged.changed) AppLog.i("Sources", "Imported stream add-ons from Nuvio")
    }

    fun runSignIn() {
        if (busy) return
        busy = true
        feedback = listOf("Signing in to Nuvio and checking profiles…")
        val e = email
        val p = password
        scope.launch {
            val res = app.nuvioImport.startImport(e, p)
            password = ""
            when (res) {
                is NuvioImport.ImportResult.Failed -> feedback = listOf(res.message)
                is NuvioImport.ImportResult.PickProfile -> {
                    pendingSession = res.session
                    feedback = if (res.session.skippedLockedCount > 0) {
                        listOf("Choose which Nuvio profile to import (${res.session.skippedLockedCount} PIN-locked skipped).")
                    } else {
                        listOf("Choose which Nuvio profile to import.")
                    }
                }
                is NuvioImport.ImportResult.Ok -> mergeAndFinish(res)
            }
            busy = false
        }
    }

    fun pickProfile(profile: NuvioImport.NuvioProfile) {
        val s = pendingSession ?: return
        if (busy) return
        busy = true
        feedback = listOf("Reading add-ons for ${profile.name}…")
        scope.launch {
            pendingSession = null
            when (val res = app.nuvioImport.importProfile(s, profile)) {
                is NuvioImport.ImportResult.Ok -> mergeAndFinish(res, s.skippedLockedCount)
                is NuvioImport.ImportResult.Failed -> feedback = listOf(res.message)
                is NuvioImport.ImportResult.PickProfile -> Unit
            }
            busy = false
        }
    }

    fun closeAndLogout() {
        val s = pendingSession
        pendingSession = null
        if (s != null) app.appScope.launch { app.nuvioImport.closeSession(s) }
        onDismiss()
    }

    TvDialog(::closeAndLogout, width = 640.dp) {
        Text("Import add-ons from Nuvio", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Relay signs in once to copy your enabled stream add-on URLs, attempts to sign out this temporary session " +
                "(keeping your Nuvio TV and phone apps signed in), and never saves your Nuvio email, password, or token. " +
                "Saved add-on URLs may contain provider keys and are kept private.",
            fontSize = Type.small, color = Palette.dim,
        )

        val session = pendingSession
        if (session == null) {
            TvTextField(
                value = email,
                onValueChange = { email = it },
                label = "Nuvio email",
                modifier = Modifier.fillMaxWidth().testTag("nuvio_email_input"),
                focusRequester = first,
                imeAction = ImeAction.Next,
            )
            TvTextField(
                value = password,
                onValueChange = { password = it },
                label = "Nuvio password",
                password = true,
                modifier = Modifier.fillMaxWidth().testTag("nuvio_password_input"),
                imeAction = ImeAction.Done,
                onDone = { runSignIn() },
            )
            feedback.forEach { Text(it, fontSize = Type.small, color = Palette.accent2) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(
                    if (busy) "Importing…" else "Import add-ons",
                    { runSignIn() },
                    key = "nuvio:import",
                    primary = true,
                    modifier = Modifier.testTag("run_nuvio_import_button"),
                )
                PillButton("Back", ::closeAndLogout, key = "nuvio:back")
            }
        } else {
            feedback.forEach { Text(it, fontSize = Type.small, color = Palette.accent2) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                session.profiles.forEachIndexed { i, p ->
                    val label = if (p.usesPrimaryAddons) "${p.name} (shared)" else p.name
                    PillButton(
                        label,
                        { pickProfile(p) },
                        key = "nuvio:prof:${p.index}",
                        focusRequester = if (i == 0) first else null,
                        primary = i == 0,
                    )
                }
                PillButton("Cancel", ::closeAndLogout, key = "nuvio:cancel")
            }
        }
    }
}

/** TorBox's device sign-in: a code and an address (and QR code) to approve on any phone or computer. */
@Composable
private fun TorBoxSignIn(onDone: () -> Unit) {
    val app = RelayApp.instance
    var start by remember { mutableStateOf<TorBoxClient.DeviceStart?>(null) }
    var message by remember { mutableStateOf("Asking TorBox for a code…") }
    LaunchedEffect(Unit) {
        val s = when (val r = app.torbox.deviceStart("Relay")) {
            is TorBoxClient.Result.Ok -> r.value
            is TorBoxClient.Result.Err -> {
                message = if (r.failure is TorBoxClient.Failure.RateLimited) "TorBox is busy. Try again in a minute." else "Couldn't reach TorBox. Check the connection and try again."
                return@LaunchedEffect
            }
        }
        start = s
        message = "Waiting for you to approve…"
        val until = System.currentTimeMillis() + s.expiresInSec * 1000L
        while (System.currentTimeMillis() < until) {
            delay(s.intervalSec * 1000L)
            when (val t = app.torbox.deviceToken(s.deviceCode)) {
                is TorBoxClient.Result.Ok -> {
                    val key = t.value ?: continue
                    val plan = (app.torbox.account(key) as? TorBoxClient.Result.Ok)?.value?.planName
                    app.store.settings = app.store.settings.copy(torboxKey = key)
                    AppLog.i("Sources", "Signed in to TorBox" + (plan?.let { " ($it plan)" } ?: ""))
                    message = "Signed in" + (plan?.let { " · $it plan" } ?: "")
                    delay(1200)
                    onDone()
                    return@LaunchedEffect
                }
                is TorBoxClient.Result.Err -> when (val f = t.failure) {
                    is TorBoxClient.Failure.RateLimited -> delay(f.retryAfterSec * 1000L)
                    // Expired or already used: TorBox won't accept this code any more.
                    is TorBoxClient.Failure.Refused -> {
                        start = null
                        message = f.detail
                        return@LaunchedEffect
                    }
                    else -> Unit
                }
            }
        }
        start = null
        message = "The code expired. Start again to get a new one."
    }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDone, width = 620.dp) {
        Text("Sign in to TorBox", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        val st = start
        if (st != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QrCode(st.verificationUrl, 180.dp)
                Spacer(Modifier.width(20.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Scan the code, or open", fontSize = Type.small, color = Palette.dim)
                    Text(st.friendlyUrl ?: "torbox.app/oauth/device", fontSize = Type.body, color = Palette.text)
                    Text("and enter", fontSize = Type.small, color = Palette.dim)
                    Text(st.code, fontSize = Type.title, fontWeight = FontWeight.Bold, color = Palette.accent)
                }
            }
        }
        Text(message, fontSize = Type.small, color = Palette.dim)
        PillButton("Cancel", onDone, key = "tb:cancel", focusRequester = first)
    }
}

private fun canOpenBrowser(ctx: Context): Boolean {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(AddonClient.AIOSTREAMS_CONFIGURE_URL))
    return intent.resolveActivity(ctx.packageManager) != null
}

private fun openBrowser(ctx: Context, url: String) {
    runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        Toast.makeText(ctx, "No web browser found on this device.", Toast.LENGTH_LONG).show()
    }
}

private fun copySensitive(ctx: Context, label: String, value: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, value)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
    AppLog.i("Sources", "$label copied to the clipboard on this TV")
    Toast.makeText(ctx, "$label copied for 60 seconds. Paste it in AIOStreams or Duck-Tools.", Toast.LENGTH_LONG).show()
    // Other apps can read the clipboard: clear it after a minute if it still holds this value.
    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
        runCatching {
            val now = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            if (now == value) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cm.clearPrimaryClip()
                else cm.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
    }, 60_000)
}

private fun readClipboard(ctx: Context): String? {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val item = cm.primaryClip?.getItemAt(0) ?: return null
    return item.coerceToText(ctx)?.toString()?.trim()
}
