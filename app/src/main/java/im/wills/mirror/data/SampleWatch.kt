package im.wills.mirror.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * One-off sample watch data for testing Home's Continue watching and history (Will asked for it in round 16):
 * 6 series and 6 films part-way through, 15 finished titles. Runs once (flag), only adds, never touches the Library.
 */
object SampleWatch {
    private const val FLAG = "sampleWatch1"
    private val showsInProgress = listOf(95396, 136315, 126308, 95480, 100088, 83867)
    private val moviesInProgress = listOf(693134, 872585, 335984, 666277, 840430, 329865)
    private val moviesDone = listOf(157336, 545611, 76341, 496243, 244786, 569094, 414906, 546554, 361743, 762504)
    private val showsDone = listOf(67070, 87108, 76331, 94605, 46648)

    suspend fun seedOnce() {
        if (Library.flag(FLAG)) return
        val now = System.currentTimeMillis()
        val hour = 3_600_000L
        val rnd = java.util.Random(16)
        val entries = coroutineScope {
            val jobs = ArrayList<kotlinx.coroutines.Deferred<Library.HistoryEntry?>>()
            // in progress: the most recent plays (last 5 days); finished titles: the 3 weeks before
            showsInProgress.forEachIndexed { i, id -> jobs += async { show(id, now - (2 + i * 17) * hour, done = false, rnd = rnd) } }
            moviesInProgress.forEachIndexed { i, id -> jobs += async { movie(id, now - (6 + i * 15) * hour, done = false, frac = 0.2f + 0.1f * i) } }
            moviesDone.forEachIndexed { i, id -> jobs += async { movie(id, now - (110 + i * 40) * hour, done = true, frac = 1f) } }
            showsDone.forEachIndexed { i, id -> jobs += async { show(id, now - (130 + i * 55) * hour, done = true, rnd = rnd) } }
            jobs.awaitAll().filterNotNull()
        }
        if (entries.size < 20) return   // offline or TMDB trouble: try again next launch
        Library.addHistory(entries)
        Library.setFlag(FLAG)
    }

    private suspend fun movie(id: Int, at: Long, done: Boolean, frac: Float): Library.HistoryEntry? = runCatching {
        val d = Tmdb.details("movie", id)
        val dur = (if (d.runtime > 0) d.runtime else 110) * 60
        val show = d.imdbId ?: d.item.title
        val pos = if (done) 0 else (dur * frac).toInt()
        Library.saveProgress(Library.progressKey(show, 0, 0), Library.Progress(pos, dur, if (done) dur else pos, at, done))
        Library.HistoryEntry(d.item, show, at, false)
    }.getOrNull()

    private suspend fun show(id: Int, at: Long, done: Boolean, rnd: java.util.Random): Library.HistoryEntry? = runCatching {
        val d = Tmdb.details("tv", id)
        val show = d.imdbId ?: d.item.title
        // finished shows stop at the end of season 1 (so "Up next" has something); in-progress ones mid season 1
        val eps = Tmdb.season(id, d.seasons.firstOrNull()?.number ?: 1)
        if (eps.isEmpty()) return@runCatching null
        val ep = if (done) eps.last() else eps[(1 + rnd.nextInt(maxOf(1, eps.size - 2))).coerceAtMost(eps.size - 1)]
        val dur = (if (ep.runtime > 0) ep.runtime else 45) * 60
        val pos = if (done) 0 else (dur * (0.25f + rnd.nextFloat() * 0.5f)).toInt()
        Library.saveProgress(Library.progressKey(show, ep.season, ep.n), Library.Progress(pos, dur, if (done) dur else pos, at, done))
        Library.saveLastEpisode(show, Library.LastEp(ep.season, ep.n, ep.name, ep.still, ep.runtime, done))
        Library.HistoryEntry(d.item, show, at, false)
    }.getOrNull()
}
