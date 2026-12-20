package dev.relay.tv.player

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.SubtitleSearch
import dev.relay.tv.ui.Focusable
import dev.relay.tv.ui.InitialFocus
import dev.relay.tv.ui.Palette
import dev.relay.tv.ui.PillButton
import dev.relay.tv.ui.TvDialog
import dev.relay.tv.ui.Type
import java.util.Locale

/** The audio tracks of what is playing, as the viewer sees them: language · format · channels. */
@OptIn(UnstableApi::class)
object AudioTracks {
    data class Option(val group: Int, val track: Int, val label: String, val selected: Boolean, val supported: Boolean)

    fun options(tracks: Tracks): List<Option> {
        val out = ArrayList<Option>()
        tracks.groups.forEachIndexed { gi, g ->
            if (g.type != C.TRACK_TYPE_AUDIO) return@forEachIndexed
            for (i in 0 until g.length) {
                out += Option(gi, i, label(g.getTrackFormat(i)), g.isTrackSelected(i), g.isTrackSupported(i))
            }
        }
        return out
    }

    /** "Hindi · Dolby Digital+ 5.1", "English · TrueHD Atmos 7.1 · Commentary". */
    fun label(f: Format): String {
        val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }?.let { code ->
            Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() && !it.equals(code, true) } ?: code.uppercase()
        } ?: "Unknown language"
        val atmos = f.sampleMimeType == MimeTypes.AUDIO_E_AC3_JOC || f.codecs?.contains("joc", ignoreCase = true) == true
        val codec = when (f.sampleMimeType) {
            MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital+"
            else -> StreamInfo.audioCodec(f.sampleMimeType)
        }
        val ch = when (f.channelCount) {
            1 -> "mono"
            2 -> "2.0"
            6 -> "5.1"
            8 -> "7.1"
            Format.NO_VALUE, 0 -> null
            else -> "${f.channelCount} ch"
        }
        val format = listOfNotNull(codec, if (atmos) "Atmos" else null, ch).joinToString(" ").ifBlank { null }
        val name = f.label?.takeIf { it.isNotBlank() && !it.equals(lang, true) }
        return listOfNotNull(lang, format, name).joinToString(" · ")
    }
}

/** The embedded subtitle tracks of what is playing, as the viewer sees them. */
@OptIn(UnstableApi::class)
object SubtitleTracks {
    data class Option(val group: Int, val track: Int, val label: String, val selected: Boolean, val supported: Boolean)

    fun options(tracks: Tracks): List<Option> {
        val out = ArrayList<Option>()
        tracks.groups.forEachIndexed { gi, g ->
            if (g.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
            for (i in 0 until g.length) {
                out += Option(gi, i, label(g.getTrackFormat(i)), g.isTrackSelected(i), g.isTrackSupported(i))
            }
        }
        return out
    }

    fun label(f: Format): String {
        val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }?.let { code ->
            Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() && !it.equals(code, true) } ?: code.uppercase()
        } ?: "Unknown language"
        val name = f.label?.takeIf { it.isNotBlank() && !it.equals(lang, true) }
        return listOfNotNull(lang, name).joinToString(" · ")
    }
}

/** Quality badge IDs for what is really playing, read from the stream's own formats. */
object StreamBadges {
    @OptIn(UnstableApi::class)
    fun of(video: Format?, audio: Format?): List<String> = buildList {
        if (video != null && video.width > 0) {
            val w = video.width
            add(
                when {
                    w >= 3400 -> "4k"
                    w >= 2400 -> "1440p"
                    w >= 1700 -> "1080p"
                    w >= 1100 -> "720p"
                    else -> "480p"
                },
            )
            when {
                video.sampleMimeType == androidx.media3.common.MimeTypes.VIDEO_DOLBY_VISION -> add("dv")
                video.colorInfo?.colorTransfer == androidx.media3.common.C.COLOR_TRANSFER_ST2084 -> add("hdr10")
                video.colorInfo?.colorTransfer == androidx.media3.common.C.COLOR_TRANSFER_HLG -> add("hlg")
            }
        }
        if (audio != null) {
            when (audio.sampleMimeType) {
                androidx.media3.common.MimeTypes.AUDIO_E_AC3_JOC -> add("atmos")
                androidx.media3.common.MimeTypes.AUDIO_E_AC3 -> add("ddp")
                androidx.media3.common.MimeTypes.AUDIO_AC3 -> add("dd")
                androidx.media3.common.MimeTypes.AUDIO_TRUEHD -> add("truehd")
                androidx.media3.common.MimeTypes.AUDIO_DTS_X -> add("dtsx")
                androidx.media3.common.MimeTypes.AUDIO_DTS_HD -> add("dtshd")
                androidx.media3.common.MimeTypes.AUDIO_DTS -> add("dts")
                androidx.media3.common.MimeTypes.AUDIO_AAC -> add("aac")
                androidx.media3.common.MimeTypes.AUDIO_OPUS -> add("opus")
                androidx.media3.common.MimeTypes.AUDIO_AC4 -> add("ac4")
            }
            when (audio.channelCount) {
                8 -> add("71")
                6 -> add("51")
                2 -> add("20")
                1 -> add("10")
            }
        }
    }
}

/** What the live "Stats for nerds" overlay shows, from one moment of playback. Pure, for tests. */
object StatsLines {
    /** Where the picture comes from: another copy by its label ("Downloaded" for a file on this device), else IPTV. */
    fun sourceName(external: Boolean, label: String?): String = if (external) label ?: "Other copy" else "IPTV"

    data class Snapshot(
        val video: Format?,
        val audio: Format?,
        val videoDecoder: String?,
        val audioDecoder: String?,
        val networkBps: Long,
        val bufferAheadMs: Long,
        val droppedFrames: Long,
        val source: String,
        val host: String?,
        val state: String,
    )

    @OptIn(UnstableApi::class)
    fun build(s: Snapshot): List<String> {
        val out = ArrayList<String>()
        out += "Source       ${s.source}" + (s.host?.let { "  ($it)" } ?: "")
        s.video?.let { v ->
            val res = if (v.width > 0 && v.height > 0) "${v.width}×${v.height}" else "?"
            val fps = if (v.frameRate > 0f) "@%.3g".format(v.frameRate) else ""
            out += "Video        $res$fps  ${StreamInfo.codec(v.sampleMimeType) ?: "?"}  ${StreamInfo.hdr(v)}"
        } ?: run { out += "Video        none" }
        out += "Video codec  ${s.videoDecoder ?: "-"}"
        s.audio?.let { a -> out += "Audio        ${AudioTracks.label(a)}" + (if (a.sampleRate > 0) "  ${a.sampleRate / 1000.0} kHz" else "") }
            ?: run { out += "Audio        none" }
        out += "Audio codec  ${s.audioDecoder ?: "passthrough / -"}"
        val bitrate = listOfNotNull(s.video?.bitrate, s.audio?.bitrate).filter { it > 0 }.sum()
        out += "Bitrate      " + (if (bitrate > 0) "%.1f Mbps".format(bitrate / 1e6) else "not stated")
        out += "Connection   " + (if (s.networkBps > 0) "%.1f Mbps".format(s.networkBps / 1e6) else "measuring…")
        out += "Buffer       %.1f s".format(s.bufferAheadMs / 1000.0)
        out += "Dropped      ${s.droppedFrames} frames"
        out += "State        ${s.state}"
        return out
    }
}

/**
 * The player's options: Switch source (where this profile can), the stream's audio and subtitle tracks, and
 * Stats for nerds. Opened with Up or Menu (controls hidden) on a TV, and the "Options" button. It opens
 * on Switch source when that is offered, else on the first track.
 */
@Composable
fun PlayerOptionsPanel(
    audio: List<AudioTracks.Option>,
    statsOn: Boolean,
    onPickAudio: (AudioTracks.Option) -> Unit,
    onToggleStats: () -> Unit,
    onDismiss: () -> Unit,
    onChooseSource: (() -> Unit)? = null,
    subtitles: List<SubtitleTracks.Option> = emptyList(),
    subtitlesDisabled: Boolean = false,
    onPickSubtitle: (SubtitleTracks.Option) -> Unit = {},
    onDisableSubtitles: () -> Unit = {},
    canSearchExternalSubtitles: Boolean = false,
    externalSubtitles: List<AddonClient.ExternalSubtitle> = emptyList(),
    externalSubtitlesLoading: Boolean = false,
    externalSubtitlesError: String? = null,
    activeExternalSubtitleId: String? = null,
    onSearchExternalSubtitles: () -> Unit = {},
    onPickExternalSubtitle: (AddonClient.ExternalSubtitle) -> Unit = {},
    /** Films and episodes: the current speed (null hides the section, as on live TV) and how to change it. */
    speed: Float? = null,
    onPickSpeed: (Float) -> Unit = {},
) {
    val first = remember { FocusRequester() }
    InitialFocus(first)
    // Pinned header keeps Options + Close reachable on landscape phones while the track/speed body scrolls.
    TvDialog(onDismiss, width = 620.dp, scrollContent = false) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Options", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
            PillButton("Close", onDismiss, key = "opt:close", compact = true)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (onChooseSource != null) PillButton("Switch source", onChooseSource, key = "opt:sources", focusRequester = first)
            Text("Audio", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
            if (audio.isEmpty()) Text("This stream has no audio track to choose.", fontSize = Type.small, color = Palette.dim)
            else if (audio.size == 1) Text("This stream has one audio track.", fontSize = Type.small, color = Palette.dim)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                audio.forEachIndexed { i, o ->
                    Focusable({ onPickAudio(o) }, Modifier.fillMaxWidth(), key = "opt:audio:${o.group}:${o.track}", shape = RoundedCornerShape(8.dp), focusRequester = if (i == 0 && onChooseSource == null) first else null) { f ->
                        Row(
                            Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Color.Transparent).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (o.selected) "✓" else " ", color = Palette.accent, fontSize = Type.body, modifier = Modifier.width(28.dp))
                            Column(Modifier.weight(1f)) {
                                Text(o.label, color = if (o.supported) Palette.text else Palette.dim, fontSize = Type.body)
                                if (!o.supported) Text("This TV can't decode this track", color = Palette.dim, fontSize = Type.caption)
                            }
                        }
                    }
                }
            }
            Text("Subtitles", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val offSelected = subtitlesDisabled || (subtitles.none { it.selected } && activeExternalSubtitleId == null)
                Focusable(
                    onDisableSubtitles,
                    Modifier.fillMaxWidth(),
                    key = "opt:sub:off",
                    shape = RoundedCornerShape(8.dp),
                    focusRequester = if (audio.isEmpty() && onChooseSource == null) first else null,
                ) { f ->
                    Row(
                        Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Color.Transparent).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (offSelected) "✓" else " ", color = Palette.accent, fontSize = Type.body, modifier = Modifier.width(28.dp))
                        Text("Off", color = Palette.text, fontSize = Type.body)
                    }
                }
                subtitles.forEach { o ->
                    val selected = o.selected && !subtitlesDisabled && activeExternalSubtitleId == null
                    Focusable({ onPickSubtitle(o) }, Modifier.fillMaxWidth(), key = "opt:sub:${o.group}:${o.track}", shape = RoundedCornerShape(8.dp)) { f ->
                        Row(
                            Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Color.Transparent).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (selected) "✓" else " ", color = Palette.accent, fontSize = Type.body, modifier = Modifier.width(28.dp))
                            Column(Modifier.weight(1f)) {
                                Text(o.label, color = if (o.supported) Palette.text else Palette.dim, fontSize = Type.body)
                                if (!o.supported) Text("This TV can't decode this track", color = Palette.dim, fontSize = Type.caption)
                            }
                        }
                    }
                }
                if (canSearchExternalSubtitles) {
                    PillButton(
                        if (externalSubtitlesLoading) "Searching subtitles…" else "Search external subtitles",
                        { if (!externalSubtitlesLoading) onSearchExternalSubtitles() },
                        key = "opt:sub:search",
                        compact = true,
                    )
                }
                if (externalSubtitlesError != null) {
                    Text(externalSubtitlesError, fontSize = Type.small, color = Palette.dim)
                }
                val limit = remember(externalSubtitles) { androidx.compose.runtime.mutableIntStateOf(SubtitleSearch.PAGE) }
                externalSubtitles.take(limit.intValue).forEach { sub ->
                    val selected = sub.id == activeExternalSubtitleId
                    Focusable({ onPickExternalSubtitle(sub) }, Modifier.fillMaxWidth(), key = "opt:extsub:${sub.id}", shape = RoundedCornerShape(8.dp)) { f ->
                        Row(
                            Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Color.Transparent).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (selected) "✓" else " ", color = Palette.accent, fontSize = Type.body, modifier = Modifier.width(28.dp))
                            Column(Modifier.weight(1f)) {
                                Text(sub.label, color = Palette.text, fontSize = Type.body)
                                val meta = listOfNotNull(sub.langCode.takeIf { it.isNotBlank() }?.uppercase(), sub.addonName.takeIf { it.isNotBlank() }).joinToString(" · ")
                                if (meta.isNotBlank()) Text(meta, color = Palette.dim, fontSize = Type.caption)
                            }
                        }
                    }
                }
                if (limit.intValue < externalSubtitles.size) {
                    PillButton("Show more (${externalSubtitles.size - limit.intValue} remaining)", {
                        limit.intValue += SubtitleSearch.PAGE
                    }, key = "opt:extsub:more", compact = true)
                }
            }
            // Speed lived in Media3's own settings menu, which Relay's controls no longer show.
            if (speed != null) {
                Text("Playback speed", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PLAYBACK_SPEEDS.forEach { v ->
                        val label = (if (v % 1f == 0f) "${v.toInt()}" else "$v") + "×"
                        PillButton(if (kotlin.math.abs(v - speed) < 0.01f) "✓ $label" else label, { onPickSpeed(v) }, key = "opt:speed:$v", compact = true)
                    }
                }
            }
            PillButton(
                if (statsOn) "Hide stats for nerds" else "Stats for nerds", onToggleStats, key = "opt:stats",
            )
        }
    }
}

/** The speeds Options offers for films and episodes. */
internal val PLAYBACK_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
