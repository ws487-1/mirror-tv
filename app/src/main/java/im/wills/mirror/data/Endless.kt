package im.wills.mirror.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Will (round 15): every TMDB list keeps filling with more titles as you move through it, until TMDB has no more.
 *
 * TMDB lists come in pages of 20 with total_pages, capped at page 500 (asking for 501 fails). Mirror's filters
 * (explicit, unreleased, anime, no artwork) can empty a page, so an empty one is skipped and the next fetched, up to 4
 * in a row. The same title can show up on two pages (popularity shifts between requests), so titles are de-duplicated.
 * Loads run in their own scope, so scrolling on while a page loads never cancels it.
 */
class Endless(
    private val fetch: suspend (page: Int) -> RowPage,
    seed: List<Item> = emptyList(),
    seedPages: Int = 0,
    seedTotal: Int = Int.MAX_VALUE,
) {
    val items = mutableStateListOf<Item>().apply { addAll(seed) }
    private val seen = seed.mapTo(HashSet()) { it.key }
    var pages = seedPages; private set
    private var total = seedTotal
    var loading by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var done by mutableStateOf(seedPages >= minOf(seedTotal, MAX_PAGE)); private set

    /** Load the next page now (no-op while one is loading or when TMDB has no more). */
    fun more() {
        if (loading || done) return
        loading = true; failed = false
        scope.launch {
            try {
                var empty = 0
                while (pages < minOf(total, MAX_PAGE) && empty < 4) {
                    val p = fetch(pages + 1)
                    pages++
                    total = maxOf(1, p.totalPages)
                    val fresh = p.items.filter { seen.add(it.key) }
                    items.addAll(fresh)
                    if (fresh.isNotEmpty()) break
                    empty++
                }
                done = pages >= minOf(total, MAX_PAGE) || empty >= 4 && items.isEmpty()
            } catch (_: Exception) { failed = true }
            loading = false
        }
    }

    /** Focus is at [index]: fetch more once it's within [ahead] titles of the end. */
    fun near(index: Int, ahead: Int) { if (index >= items.size - ahead) more() }

    /** Whether there's more to show past [count] titles (loaded already, or still to come). */
    fun hasMore(count: Int) = items.size > count || !done

    companion object {
        const val MAX_PAGE = 500
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}
