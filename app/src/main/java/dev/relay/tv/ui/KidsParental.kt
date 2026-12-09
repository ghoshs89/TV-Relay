package dev.relay.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.KidsAge
import dev.relay.tv.data.KidsApprovals
import dev.relay.tv.data.KidsChannels
import dev.relay.tv.data.Profile
import dev.relay.tv.data.ProviderNames
import dev.relay.tv.data.SearchText
import dev.relay.tv.data.TitleVersions

/** Saves a changed kids profile, and updates the one on screen when it is that one. */
private fun saveProfile(updated: Profile) {
    val app = RelayApp.instance
    app.store.profiles = app.store.profiles.map { if (it.id == updated.id) updated else it }
    if (app.session.profile?.id == updated.id) app.session.profile = updated
}

private fun currentProfile(id: String): Profile? = RelayApp.instance.store.profiles.firstOrNull { it.id == id }

/** One row of a parental list: a name, what it is, and whether it is allowed. */
private class Choice(val key: String, val label: String, val detail: String, val keys: List<String>)

/**
 * Settings → Profiles & parental controls → Live TV channels for a kids profile. Only the channels chosen
 * here show on that profile (fail-closed). Children's channels Relay recognises are suggested with an age.
 */
@Composable
fun KidsChannelsDialog(profileId: String, onDismiss: () -> Unit) {
    val app = RelayApp.instance
    app.store.version.intValue
    val p = currentProfile(profileId) ?: return onDismiss()
    val catalog = app.catalog
    val age = p.kidsAge() ?: 0
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // Both look at every channel (tens of thousands), so they run off the screen thread.
    val channels = catalog.channels
    val suggestedOrNull by produceState<List<Pair<dev.relay.tv.data.Channel, Int>>?>(null, channels) {
        value = withContext(Dispatchers.Default) {
            channels.mapNotNull { ch -> KidsChannels.suggestedAge(ch.name)?.let { ch to it } }
                .distinctBy { (ch, _) -> catalog.kidsChannelKeys(ch.id).last() }
                .sortedWith(compareBy({ it.second }, { ProviderNames.clean(it.first.name).lowercase() }))
                .take(300)
        }
    }
    val suggested = suggestedOrNull.orEmpty()
    val found by produceState(emptyList<dev.relay.tv.data.Channel>(), query, channels) {
        value = if (query.isBlank()) emptyList()
        else withContext(Dispatchers.Default) {
            val m = SearchText.matcher(query) ?: return@withContext emptyList()
            channels.filter { m(it.name) }.distinctBy { catalog.kidsChannelKeys(it.id).last() }.take(60)
        }
    }
    val allowed = p.kidsChannels.toHashSet()
    fun isOn(id: Int) = catalog.kidsChannelKeys(id).any { it in allowed }
    fun toggle(id: Int) {
        val keys = catalog.kidsChannelKeys(id)
        val now = currentProfile(profileId) ?: return
        val next = if (keys.any { it in now.kidsChannels }) now.kidsChannels - keys.toSet() else (now.kidsChannels + keys).distinct()
        saveProfile(now.copy(kidsChannels = next))
    }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 680.dp, scrollContent = false) {
        Text("Live TV channels for ${p.name}", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Only the channels you allow here show on this profile. Programmes on a channel change by the hour and " +
                "providers rarely rate them, so nothing else is let through. ${p.kidsChannels.size / 2} allowed.",
            fontSize = Type.small, color = Palette.dim,
        )
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                "Allow suggested up to age $age",
                {
                    val now = currentProfile(profileId) ?: return@PillButton
                    val add = suggested.filter { it.second <= age }.flatMap { catalog.kidsChannelKeys(it.first.id) }
                    saveProfile(now.copy(kidsChannels = (now.kidsChannels + add).distinct()))
                    AppLog.i("Access", "Allowed ${add.size / 2} suggested channels on a kids profile")
                },
                primary = true, focusRequester = first, key = "kc:all",
            )
            PillButton("Find a channel", { finding = true }, key = "kc:find")
            PillButton("Done", onDismiss, key = "kc:done")
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (found.isNotEmpty()) {
                item(key = "h:found") { Text("Found for “$query”", color = Palette.dim, fontSize = Type.small) }
                items(found, key = { "f:${it.id}" }) { ch ->
                    ListRow(
                        ProviderNames.clean(ch.name), { toggle(ch.id) }, key = "kcf:${ch.id}",
                        trailing = if (isOn(ch.id)) "Allowed ✓" else "Allow",
                        selected = isOn(ch.id),
                    )
                }
            }
            item(key = "h:sug") {
                Text(
                    if (suggestedOrNull == null) "Looking for children's channels…"
                    else if (suggested.isEmpty()) "Relay didn't recognise any children's channels in your playlist. Use Find a channel."
                    else "Children's channels Relay recognised",
                    color = Palette.dim, fontSize = Type.small,
                )
            }
            items(suggested, key = { "s:${it.first.id}" }) { (ch, a) ->
                ListRow(
                    ProviderNames.clean(ch.name), { toggle(ch.id) }, key = "kcs:${ch.id}",
                    trailing = KidsChannels.ageLabel(a) + " · " + (if (isOn(ch.id)) "Allowed ✓" else "Allow"),
                    selected = isOn(ch.id),
                )
            }
        }
    }
    if (finding) {
        TextEditDialog("Find a channel", query, { finding = false }, { v -> query = v.trim(); finding = false }, hint = "Part of the channel's name")
    }
}

/**
 * Settings → Profiles & parental controls → Approve titles for a kids profile. Films and series without an
 * age certificate stay hidden on kids profiles (fail-closed) until approved here, one by one or a whole
 * children's category at a time.
 */
@Composable
fun KidsApprovalsDialog(profileId: String, onDismiss: () -> Unit) {
    val app = RelayApp.instance
    app.store.version.intValue
    val p = currentProfile(profileId) ?: return onDismiss()
    val catalog = app.catalog
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val approved = p.kidsApproved.toHashSet()
    // Children's, family and animation categories (by name), films then series.
    val cats = remember(catalog.vodCats, catalog.seriesCats) {
        val vod = catalog.vodCats.filter { !it.adult && KidsAge.categoryCues(it.name).let { c -> c.forChildren && !c.blocked } }
            .map { c -> Choice(KidsApprovals.categoryKey(false, c.id), "Films · " + ProviderNames.clean(c.name), "${catalog.moviesByCat[c.id]?.size ?: 0}", emptyList()) }
        val ser = catalog.seriesCats.filter { !it.adult && KidsAge.categoryCues(it.name).let { c -> c.forChildren && !c.blocked } }
            .map { c -> Choice(KidsApprovals.categoryKey(true, c.id), "Series · " + ProviderNames.clean(c.name), "${catalog.seriesByCat[c.id]?.size ?: 0}", emptyList()) }
        vod + ser
    }
    // Searching about 220,000 titles happens off the screen thread, like the channel search.
    val found by produceState(emptyList<Choice>(), query, catalog.libraryVersion) {
        value = if (query.isBlank()) emptyList()
        else withContext(Dispatchers.Default) {
            val m = SearchText.matcher(query) ?: return@withContext emptyList()
            val movies = catalog.movies.asSequence().filter { m(it.name) }.take(40).map { t ->
                val gk = TitleVersions.groupKey(false, t.name, t.year, t.tmdbId)
                val age = KidsAge.suggestedAge(t.name, catalog.vodCatName(t.categoryId))
                Choice(KidsApprovals.titleKey(gk), "Film · " + t.name, age?.let { "looks like ${KidsChannels.ageLabel(it).lowercase()}" } ?: "", emptyList())
            }
            val series = catalog.series.asSequence().filter { m(it.name) }.take(40).map { t ->
                val gk = TitleVersions.groupKey(true, t.name, t.year, t.tmdbId)
                val age = KidsAge.suggestedAge(t.name, catalog.seriesCatName(t.categoryId))
                Choice(KidsApprovals.titleKey(gk), "Series · " + t.name, age?.let { "looks like ${KidsChannels.ageLabel(it).lowercase()}" } ?: "", emptyList())
            }
            (movies + series).distinctBy { it.key }.toList()
        }
    }
    fun toggle(key: String) {
        val now = currentProfile(profileId) ?: return
        saveProfile(now.copy(kidsApproved = KidsApprovals.toggle(now.kidsApproved, key)))
    }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 700.dp, scrollContent = false) {
        Text("Approve titles for ${p.name}", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Films and series with an age certificate show by the child's age. Those without one stay hidden " +
                "until you approve them here: a whole children's category, or single titles (Find a title). " +
                "Titles with a horror or adult word stay hidden even in an approved category.",
            fontSize = Type.small, color = Palette.dim,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Find a title", { finding = true }, primary = true, focusRequester = first, key = "ka:find")
            PillButton("Done", onDismiss, key = "ka:done")
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (found.isNotEmpty()) {
                item(key = "h:found") { Text("Found for “$query”", color = Palette.dim, fontSize = Type.small) }
                items(found, key = { "f:${it.key}" }) { c ->
                    ListRow(
                        c.label, { toggle(c.key) }, key = "kaf:${c.key}",
                        trailing = listOf(c.detail, if (c.key in approved) "Approved ✓" else "Approve").filter { it.isNotBlank() }.joinToString(" · "),
                        selected = c.key in approved,
                    )
                }
            }
            item(key = "h:cats") {
                Text(
                    if (cats.isEmpty()) "No children's categories found by name. Use Find a title." else "Children's categories (titles in each)",
                    color = Palette.dim, fontSize = Type.small,
                )
            }
            items(cats, key = { "c:${it.key}" }) { c ->
                ListRow(
                    c.label, { toggle(c.key) }, key = "kac:${c.key}",
                    trailing = c.detail + " · " + (if (c.key in approved) "Approved ✓" else "Approve"),
                    selected = c.key in approved,
                )
            }
        }
    }
    if (finding) {
        TextEditDialog("Find a title", query, { finding = false }, { v -> query = v.trim(); finding = false }, hint = "Part of the film or series name")
    }
}
