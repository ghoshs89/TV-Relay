@file:OptIn(coil.annotation.ExperimentalCoilApi::class)

package dev.relay.tv.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.imageLoader
import dev.relay.tv.data.DownloadCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun File.fileBytes(): Long = walkTopDown().filter(File::isFile).sumOf(File::length)

@Composable
internal fun StorageSettings(kidsLocked: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sample by remember { mutableStateOf<Map<String, Long>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var clearing by remember { mutableStateOf(false) }
    val loader = context.imageLoader
    LaunchedEffect(revision) {
        val downloads = if (kidsLocked) null else DownloadCenter.list().sumOf { it.bytes }
        sample = withContext(Dispatchers.IO) {
            buildMap {
                val info = context.applicationInfo
                put("Installed APK files", (listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()).sumOf { File(it).length() })
                put("Artwork cache", context.cacheDir.resolve("images").fileBytes())
                put("Title metadata and lists", listOf("tmdb", "lists").sumOf { context.cacheDir.resolve(it).fileBytes() })
                put("IPTV catalogue files", context.filesDir.resolve("catalog").fileBytes())
                put("External TV guide", context.filesDir.resolve("xmltv.json").let { if (it.isFile) it.length() else 0L })
                put("Live TV pause buffer", context.cacheDir.resolve("timeshift").fileBytes())
                if (downloads != null) put("Downloads for this account", downloads)
            }
        }
    }
    Column {
        sample?.forEach { (label, bytes) ->
            Text("$label · ${Formatter.formatFileSize(context, bytes)}", color = Palette.text)
            Spacer(Modifier.height(8.dp))
        } ?: Text("Measuring storage…", color = Palette.dim)
        loader.diskCache?.let {
            Text("Artwork limit · ${Formatter.formatFileSize(context, it.maxSize)}", color = Palette.dim)
        }
        Spacer(Modifier.height(12.dp))
        if (!kidsLocked && !clearing) {
            PillButton("Clear artwork and metadata cache", {
                clearing = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            loader.diskCache?.clear()
                            // Title details, lists and shared log files are fetched or made again when needed.
                            // Never the library, the guide or downloads.
                            listOf("tmdb", "lists", "share").forEach { context.cacheDir.resolve(it).deleteRecursively() }
                        }
                        loader.memoryCache?.clear()
                        revision++
                    } finally {
                        clearing = false
                    }
                }
            }, key = "storage:clear-artwork")
        }
        if (clearing) Text("Clearing the cache…", color = Palette.dim)
    }
}
