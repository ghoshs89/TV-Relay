package dev.relay.tv.data

/** Search-only sources. Never add the public endpoint to stream lookup, account setup or backups. */
internal class SubtitleProvider(val base: String, val meta: AddonMeta?) {
    val id = AddonClient.addonIdentity(base)
    override fun toString() = if (base == PUBLIC) "OpenSubtitles v3" else "Add-on $id"

    companion object {
        const val PUBLIC = "https://opensubtitles-v3.strem.io"
        private const val MANIFEST = "org.stremio.opensubtitlesv3"
        private val builtin = SubtitleProvider(PUBLIC, AddonMeta(
            id = AddonClient.addonIdentity(PUBLIC), name = "OpenSubtitles v3", manifestId = MANIFEST,
            resources = listOf("subtitles"), types = listOf("movie", "series"), idPrefixes = listOf("tt"),
        ))

        /** No manifest fetch or DNS lookup when opening the options panel. */
        fun enabled(
            settings: Settings, metas: Map<String, AddonMeta>, adult: Boolean, kind: String,
        ): List<SubtitleProvider> {
            if (!adult || kind !in setOf("movie", "episode")) return emptyList()
            val type = if (kind == "episode") "series" else "movie"
            val providers = mutableListOf<SubtitleProvider>()
            var installedPublic = false
            for (raw in settings.addonUrls) {
                val base = if (raw.startsWith("https://", ignoreCase = true)) AddonClient.normalise(raw) ?: continue
                    else raw.trimEnd('/')
                val id = AddonClient.addonIdentity(raw)
                val meta = metas[id] ?: metas[AddonClient.addonIdentity(base)]
                val public = base == PUBLIC || meta?.manifestId == MANIFEST
                if (public) {
                    if (installedPublic) continue
                    installedPublic = true
                }
                if (id in settings.disabledAddonIds || AddonClient.addonIdentity(base) in settings.disabledAddonIds) continue
                if (base == PUBLIC) {
                    if (settings.openSubtitlesV3) providers += builtin
                } else if (AddonClient.supportsSubtitles(meta, type)) {
                    providers += SubtitleProvider(base, meta)
                }
            }
            if (settings.openSubtitlesV3 && !installedPublic && builtin.id !in settings.disabledAddonIds) providers += builtin
            return providers.distinctBy { it.id }
        }
    }
}
