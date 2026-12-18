@file:OptIn(coil.annotation.ExperimentalCoilApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.relay.tv.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.imageLoader
import dev.relay.tv.RelayApp
import dev.relay.tv.data.CacheTier
import dev.relay.tv.data.DownloadCenter
import dev.relay.tv.data.TempFileCleanup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CACHE_PROFILES = listOf("auto", "lightweight", "balanced", "high")
private val TIMESHIFT_CAPS_MB = listOf(0, 128, 256, 512, 1024)

internal fun timeshiftCapLabel(mb: Int): String = when (mb) {
    0 -> "Off"
    128 -> "128 MiB (~2–4 min)"
    256 -> "256 MiB (~4–8 min)"
    512 -> "512 MiB (~8–15 min)"
    1024 -> "1024 MiB (~17–30 min)"
    else -> "$mb MiB"
}

@Composable
internal fun StorageSettings(kidsLocked: Boolean) {
    val app = RelayApp.instance
    val store = app.store
    store.version.intValue
    val s = store.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var breakdown by remember { mutableStateOf<TempFileCleanup.StorageBreakdown?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var clearing by remember { mutableStateOf(false) }
    var statusNote by remember { mutableStateOf<String?>(null) }
    val loader = context.imageLoader
    val resolvedTier = app.resolveCacheTier()
    val cacheBudgetBytes = resolvedTier.artworkBytes + resolvedTier.metadataBytes + resolvedTier.discoveryBytes

    LaunchedEffect(revision, s.cacheProfile) {
        val downloads = if (kidsLocked) 0L else DownloadCenter.list().sumOf { it.bytes }
        breakdown = withContext(Dispatchers.IO) {
            TempFileCleanup.measure(context, downloads, cacheBudgetBytes)
        }
    }

    Column(Modifier.fillMaxWidth().widthIn(max = 900.dp)) {
        val b = breakdown
        if (b != null) {
            fun fmt(bytes: Long) = Formatter.formatFileSize(context, bytes)

            Text("Device RAM · ${b.ramUsedMb} / ${b.ramTotalMb} MB", color = Palette.text)
            Spacer(Modifier.height(6.dp))

            val cacheUsed = b.artworkBytes + b.metadataBytes
            val artworkLimit = loader.diskCache?.maxSize ?: resolvedTier.artworkBytes
            val cacheBudget = (artworkLimit + resolvedTier.metadataBytes + resolvedTier.discoveryBytes).coerceAtLeast(1L)
            val ratio = (cacheUsed.toFloat() / cacheBudget.toFloat()).coerceIn(0f, 1f)
            Text("Cache usage · ${fmt(cacheUsed)} / ${fmt(cacheBudget)}", color = Palette.text, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Palette.surface2),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(ratio)
                        .fillMaxHeight()
                        .background(if (ratio > 0.9f) Palette.danger else Palette.accent),
                )
            }
            Spacer(Modifier.height(10.dp))

            Text("Installed app size · ${fmt(b.appApkBytes)}", color = Palette.text)
            Spacer(Modifier.height(6.dp))
            Text("Downloaded updates · ${fmt(b.apkBytes)}", color = Palette.text)
            Spacer(Modifier.height(6.dp))
            Text("Artwork cache · ${fmt(b.artworkBytes)}", color = Palette.text)
            Spacer(Modifier.height(6.dp))
            Text("Title metadata and lists · ${fmt(b.metadataBytes)}", color = Palette.text)
            Spacer(Modifier.height(6.dp))
            Text("IPTV catalogue files · ${fmt(b.catalogBytes)}", color = Palette.text)
            Spacer(Modifier.height(6.dp))
            Text("External TV guide · ${fmt(b.guideBytes)}", color = Palette.text)
            Spacer(Modifier.height(6.dp))
            Text("Live TV pause buffer · ${fmt(b.timeshiftBytes)}", color = Palette.text)
            Spacer(Modifier.height(6.dp))
            Text("Temporary files · ${fmt(b.tempBytes)}", color = Palette.text)
            if (!kidsLocked) {
                Spacer(Modifier.height(6.dp))
                Text("Downloads for this account · ${fmt(b.downloadBytes)}", color = Palette.text)
            }
        } else {
            Text("Measuring storage…", color = Palette.dim)
        }

        loader.diskCache?.let {
            Spacer(Modifier.height(6.dp))
            Text("Artwork limit · ${Formatter.formatFileSize(context, it.maxSize)}", color = Palette.dim, fontSize = Type.small)
        }

        Spacer(Modifier.height(14.dp))

        val profileLabel = when (s.cacheProfile) {
            "lightweight" -> "Lightweight (${CacheTier.LIGHTWEIGHT.totalMb} MB)"
            "balanced" -> "Balanced (${CacheTier.BALANCED.totalMb} MB)"
            "high" -> "High quality (${CacheTier.HIGH.totalMb} MB)"
            else -> "Auto (${resolvedTier.label})"
        }
        ListRow(
            "Cache profile",
            onClick = {
                if (kidsLocked) return@ListRow
                val idx = CACHE_PROFILES.indexOf(s.cacheProfile).let { if (it < 0) 0 else it }
                val next = CACHE_PROFILES[(idx + 1) % CACHE_PROFILES.size]
                store.settings = store.settings.copy(cacheProfile = next)
                app.applyCacheProfile(app.resolveCacheTier())
                revision++
            },
            key = "storage:cache-profile",
            trailing = profileLabel,
            scaleOnFocus = 1f,
        )
        Text(
            "Metadata and list cache limits apply immediately; artwork cache limit applies on next restart.",
            color = Palette.dim,
            fontSize = Type.caption,
        )

        Spacer(Modifier.height(8.dp))

        val currentCapMb = if (!s.timeshift) 0 else if (s.timeshiftMaxMb in TIMESHIFT_CAPS_MB) s.timeshiftMaxMb else 256
        ListRow(
            "Timeshift limit",
            onClick = {
                if (kidsLocked) return@ListRow
                val idx = TIMESHIFT_CAPS_MB.indexOf(currentCapMb).let { if (it < 0) 2 else it }
                val nextMb = TIMESHIFT_CAPS_MB[(idx + 1) % TIMESHIFT_CAPS_MB.size]
                store.settings = store.settings.copy(timeshift = nextMb > 0, timeshiftMaxMb = nextMb)
            },
            key = "storage:timeshift-cap",
            trailing = timeshiftCapLabel(currentCapMb),
            scaleOnFocus = 1f,
        )

        Spacer(Modifier.height(12.dp))

        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!kidsLocked && !clearing) {
                PillButton("Clear artwork cache", {
                    clearing = true
                    statusNote = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                loader.diskCache?.clear()
                            }
                            loader.memoryCache?.clear()
                            statusNote = "Artwork cache cleared."
                            revision++
                        } finally {
                            clearing = false
                        }
                    }
                }, key = "storage:clear-artwork")

                PillButton("Clear temporary files", {
                    clearing = true
                    statusNote = null
                    scope.launch {
                        try {
                            val freed = withContext(Dispatchers.IO) {
                                TempFileCleanup.clean(
                                    cacheDir = context.cacheDir,
                                    filesDir = context.filesDir,
                                    catalogLoading = app.catalog.loading,
                                    updaterBusy = dev.relay.tv.update.Updater.busy,
                                    clearLogsShare = true,
                                )
                            }
                            statusNote = "Freed ${Formatter.formatFileSize(context, freed)} of temporary files."
                            revision++
                        } finally {
                            clearing = false
                        }
                    }
                }, key = "storage:clear-temp")

                PillButton(
                    if (app.catalog.loading) "Rebuilding catalogue…" else "Rebuild catalogue",
                    {
                        if (!app.catalog.loading) {
                            statusNote = "Rebuilding catalogue…"
                            app.appScope.launch { app.catalog.load(force = true) }
                        }
                    },
                    key = "storage:rebuild-catalog",
                )
            }

            PillButton("Manage downloads", {
                Dest.DOWNLOADS.open(app.ui)
            }, key = "storage:manage-downloads")
        }

        if (clearing) {
            Spacer(Modifier.height(8.dp))
            Text("Clearing…", color = Palette.dim, fontSize = Type.small)
        }
        statusNote?.let { note ->
            Spacer(Modifier.height(8.dp))
            Text(note, color = Palette.accent2, fontSize = Type.small)
        }
    }
}

