package dev.relay.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.TitleListCache
import dev.relay.tv.data.TitleQuery
import dev.relay.tv.data.TitleSource
import dev.relay.tv.data.buildTitleList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** What a Movies or Series grid shows: the list, and whether it is the previous category's still being replaced. */
class TitleListState<T>(val items: List<T>?, val stale: Boolean)

/** Remembers the last list shown outside composition state, so it can stay up while the next one is built. */
private class LastShown<T> {
    var items: List<T>? = null
    var query: TitleQuery? = null
}

/**
 * What a grid shows while lists are built (pure, so it can be tested). The exact list when it is ready.
 * Otherwise the last list: usable when it was for the same [TitleQuery] (only the library or the language
 * guesses moved, which happens often while titles are enriched in the background), and dimmed
 * ([TitleListState.stale], not focusable) only when the viewer chose another category or filter.
 */
object TitleListPick {
    fun <T> of(query: TitleQuery, exact: List<T>?, last: List<T>?, lastQuery: TitleQuery?): TitleListState<T> = when {
        exact != null -> TitleListState(exact, stale = false)
        last == null -> TitleListState(null, stale = false)
        else -> TitleListState(last, stale = lastQuery != query)
    }
}

/**
 * The list for a Movies or Series category. It is built off the screen thread, and the last few
 * are kept in [cache], so coming back to a category shows it at once. While a new category's first
 * build runs, the previous list stays on screen and is marked [TitleListState.stale] so the grid can
 * dim it; a rebuild of the same category keeps the current list usable. Null items only before
 * anything has been shown.
 */
@Composable
fun <T> rememberTitleList(
    label: String,
    query: TitleQuery,
    generation: Long,
    cache: TitleListCache<T>,
    source: TitleSource<T>,
): TitleListState<T> {
    var built by remember(generation, query.kidsProfileId, query.kidsApprovals) {
        mutableStateOf<Pair<TitleQuery, List<T>>?>(null)
    }
    val last = remember(query.kidsProfileId, query.kidsAge, query.kidsApprovals, generation.takeIf { query.kidsAge != null }) {
        LastShown<T>()
    }
    val currentQuery by androidx.compose.runtime.rememberUpdatedState(query)
    val currentGeneration by androidx.compose.runtime.rememberUpdatedState(generation)
    LaunchedEffect(query, generation) {
        if (cache.get(generation, query) == null) {
            val t0 = System.currentTimeMillis()
            val items = withContext(Dispatchers.Default) { buildTitleList(source, query) { ensureActive() } }
            val app = dev.relay.tv.RelayApp.instance
            if (currentQuery != query || currentGeneration != generation ||
                (query.kidsProfileId != null && (app.session.profileId != query.kidsProfileId ||
                    app.catalog.kidsApprovals() != query.kidsApprovals))) {
                return@LaunchedEffect
            }
            cache.put(generation, query, items)
            built = query to items
            val ms = System.currentTimeMillis() - t0
            AppLog.d("Library", "$label list: $ms ms, ${items.size} titles")
            if (ms > 150) AppLog.w("Library", "$label list took $ms ms off the screen thread (${items.size} titles)")
        }
    }
    val exact = cache.get(generation, query) ?: built?.takeIf { it.first == query }?.second
    val state = TitleListPick.of(query, exact, last.items, last.query)
    if (exact != null) {
        last.items = exact
        last.query = query
    }
    return state
}
