package dev.relay.tv.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * What the log must never show for TorBox and add-ons (AppLog.secrets): the add-on addresses (and the account keys
 * add-ons put in their path) and the one-time CDN links the player is handed. The TorBox key is added separately.
 */
object SourceSecrets {
    private val links = ConcurrentHashMap.newKeySet<String>()

    fun of(addonUrls: List<String>): List<String> {
        val out = ArrayList<String>()
        for (u in addonUrls) {
            out += u
            val parsed = u.toHttpUrlOrNull() ?: continue
            // Path pieces long enough to be a key or an encoded configuration.
            parsed.pathSegments.filter { it.length >= 12 }.let(out::addAll)
            // Query strings and parameter values that may carry auth tokens or API keys.
            parsed.encodedQuery?.takeIf { it.length >= 12 }?.let(out::add)
            for (i in 0 until parsed.querySize) {
                parsed.queryParameterValue(i)?.takeIf { it.length >= 8 }?.let(out::add)
            }
        }
        return out + links
    }

    /** A CDN link in use; remembered (in memory only) so a log line or crash report can't reveal it. */
    fun remember(link: String) {
        if (links.size > 50) links.clear()
        links += link
    }
}

/** Canonical URL deduplication and metadata/disabled-ID remapping for configured add-ons. */
object AddonUrls {
    data class DedupeResult(
        val urls: List<String>,
        val disabledIds: Set<String>,
        val metas: Map<String, AddonMeta>,
        val changed: Boolean,
    )

    /**
     * Normalizes [urls], collapses exact canonical duplicates preserving first occurrence, keeps the surviving
     * entry enabled if ANY collapsed duplicate was enabled (only disabled if ALL collapsed copies were disabled),
     * and remaps legacy raw-URL [metas] keys to canonical [AddonClient.addonIdentity] keys before pruning orphans.
     */
    fun dedupe(
        urls: List<String>,
        disabledIds: Set<String>,
        metas: Map<String, AddonMeta> = emptyMap(),
    ): DedupeResult {
        val outUrls = ArrayList<String>(urls.size)
        val enabledByCanonId = LinkedHashMap<String, Boolean>()
        val bestMetaByCanonId = LinkedHashMap<String, AddonMeta>()

        for (raw in urls) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val canon = AddonClient.normalise(trimmed) ?: trimmed.trimEnd('/')
            val rawId = AddonClient.rawAddonIdentity(raw)
            val canonId = AddonClient.addonIdentity(canon)

            if (canonId !in enabledByCanonId) {
                outUrls += canon
                enabledByCanonId[canonId] = false
            }
            val copyDisabled = rawId in disabledIds || canonId in disabledIds
            if (!copyDisabled) {
                // Surviving entry stays enabled if ANY collapsed copy was enabled.
                enabledByCanonId[canonId] = true
            }

            // Pick the freshest cached metadata among rawId and canonId for this canonical URL.
            for (candidateKey in listOf(canonId, rawId)) {
                val m = metas[candidateKey] ?: continue
                val remapped = if (m.id == canonId) m else m.copy(id = canonId)
                val existing = bestMetaByCanonId[canonId]
                if (existing == null || remapped.lastCheckedAt > existing.lastCheckedAt) {
                    bestMetaByCanonId[canonId] = remapped
                }
            }
        }

        val nextDisabled = enabledByCanonId.filterValues { enabled -> !enabled }.keys.toSet()
        val changed = outUrls != urls || nextDisabled != disabledIds || bestMetaByCanonId != metas
        return DedupeResult(outUrls, nextDisabled, bestMetaByCanonId, changed)
    }
}

/** The TorBox and add-on part of the phone page and in-app add-on intake. */
data class SourcesForm(
    val torbox: String = "",
    val removeTorbox: Boolean = false,
    /** One address per line. Appends to [existingAddons] unless [replaceAddons] is true. */
    val addons: String = "",
    val removeAddons: Boolean = false,
    val existingAddons: List<String> = emptyList(),
    val replaceAddons: Boolean = false,
    val removeAddonIndex: Int? = null,
)

/**
 * Checks what came from the phone or in-app dialog before saving: the TorBox key against TorBox (`user/me`), each
 * add-on address against its manifest. Lines are shown on the phone and the TV and never contain a key or a full
 * address.
 */
object SourcesIntake {
    sealed interface AddonCheck {
        data class Ok(val name: String) : AddonCheck
        data class Rejected(val reason: String) : AddonCheck
    }

    suspend fun process(
        form: SourcesForm,
        checkTorbox: suspend (String) -> TorBoxClient.Result<TorBoxClient.Account>,
        checkAddon: suspend (String) -> AddonCheck,
        apply: (torboxKey: String?, addons: List<String>?) -> Unit,
    ): KeysResult {
        val lines = ArrayList<String>()
        var newKey: String? = null
        when (val a = KeyText.action(form.torbox, form.removeTorbox)) {
            KeyAction.Leave -> Unit
            KeyAction.Remove -> {
                newKey = ""
                lines += "TorBox key removed"
            }
            is KeyAction.Check -> when (val r = checkTorbox(a.key)) {
                is TorBoxClient.Result.Ok -> {
                    newKey = a.key
                    lines += "TorBox key saved (${r.value.planName} plan)"
                }
                is TorBoxClient.Result.Err -> lines += when (r.failure) {
                    TorBoxClient.Failure.BadKey -> "TorBox didn't accept that key. Copy it again from TorBox → Settings → API key."
                    TorBoxClient.Failure.Unreachable -> "TorBox didn't answer. Check the TV's connection and try again."
                    is TorBoxClient.Failure.RateLimited -> "TorBox is busy. Try again in a minute."
                    else -> "TorBox refused the key."
                }
            }
        }
        var newAddons: List<String>? = null
        val rmIdx = form.removeAddonIndex
        when {
            form.removeAddons -> {
                newAddons = emptyList()
                lines += "Add-ons removed"
            }
            rmIdx != null && rmIdx in form.existingAddons.indices -> {
                val removed = form.existingAddons[rmIdx]
                val host = removed.toHttpUrlOrNull()?.host ?: "add-on"
                newAddons = form.existingAddons.filterIndexed { i, _ -> i != rmIdx }
                lines += "Removed add-on · $host"
            }
            form.addons.isNotBlank() -> {
                val baseExisting = AddonUrls.dedupe(form.existingAddons, emptySet()).urls
                val planned = if (form.replaceAddons) ArrayList<String>() else baseExisting.toMutableList()
                val kept = ArrayList<String>()
                for (raw in form.addons.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
                    val hint = AddonClient.configurePageHint(raw)
                    if (hint != null) {
                        lines += hint
                        continue
                    }
                    val base = AddonClient.normalise(raw)
                    if (base == null) {
                        lines += "Skipped an address that isn't a web address (plain http only works on your home network)"
                        continue
                    }
                    val host = base.toHttpUrlOrNull()?.host ?: "add-on"
                    if (base in planned) {
                        lines += "Already saved: $host"
                        continue
                    }
                    if (planned.size >= AddonClient.MAX_ADDONS) {
                        lines += "Skipped $host: limit of ${AddonClient.MAX_ADDONS} add-ons reached (remove one first)"
                        continue
                    }
                    when (val c = checkAddon(base)) {
                        is AddonCheck.Ok -> {
                            planned += base
                            kept += base
                            lines += "Add-on saved: ${c.name} · $host"
                        }
                        is AddonCheck.Rejected -> lines += "Skipped $host: ${c.reason}"
                    }
                }
                if ((kept.isNotEmpty() || form.replaceAddons) && planned != form.existingAddons) {
                    if (kept.isNotEmpty()) newAddons = planned
                }
            }
        }
        if (newKey == null && newAddons == null) {
            return KeysResult(lines.ifEmpty { listOf("Nothing to save: the boxes were empty") }, changed = false)
        }
        apply(newKey, newAddons)
        return KeysResult(lines, changed = true)
    }

    /** Validates and appends supported add-ons imported from a Stremio or Nuvio account, respecting the add-on limit. */
    suspend fun mergeImported(
        existingAddons: List<String>,
        imported: List<StremioImport.ImportedAddon>,
        checkAddon: suspend (String) -> AddonCheck,
        apply: (List<String>) -> Unit,
        sourceName: String = "Stremio",
    ): KeysResult {
        if (imported.isEmpty()) {
            return KeysResult(listOf("No supported add-ons found in that $sourceName account."), changed = false)
        }
        val lines = ArrayList<String>()
        val baseExisting = AddonUrls.dedupe(existingAddons, emptySet()).urls
        val planned = baseExisting.toMutableList()
        val kept = ArrayList<String>()
        for (item in imported) {
            val canon = AddonClient.normalise(item.baseUrl) ?: continue
            if (canon in planned) {
                lines += "Already saved: ${item.name} · ${item.host}"
                continue
            }
            if (planned.size >= AddonClient.MAX_ADDONS) {
                lines += "Skipped ${item.name} · ${item.host}: limit of ${AddonClient.MAX_ADDONS} add-ons reached"
                continue
            }
            when (val c = checkAddon(canon)) {
                is AddonCheck.Ok -> {
                    planned += canon
                    kept += canon
                    lines += "Imported: ${c.name} · ${item.host}"
                }
                is AddonCheck.Rejected -> lines += "Skipped ${item.host}: ${c.reason}"
            }
        }
        if (kept.isEmpty() || planned == existingAddons) {
            return KeysResult(lines.ifEmpty { listOf("No new add-ons were added.") }, changed = false)
        }
        apply(planned)
        return KeysResult(lines, changed = true)
    }
}
