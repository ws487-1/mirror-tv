package im.wills.mirror.ui

import android.net.Uri
import android.os.SystemClock
import im.wills.mirror.data.Addons
import im.wills.mirror.data.Details
import im.wills.mirror.data.Episode
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Stream
import im.wills.mirror.data.Tmdb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import org.json.JSONObject
import java.time.LocalDate

/**
 * Lets something outside Mirror (Will's voice control, over ADB) say what to play and see how it went. Nothing here shows
 * in Mirror or runs until a link arrives.
 *
 *   mirror://play?title=Bones&type=tv              the episode in progress, or the next one; a movie plays or resumes
 *   mirror://play?imdb=tt0460627&season=3&episode=4    (or tmdb=1911&type=tv, or title= with year=)
 *   mirror://play?title=Bones&episode=latest       the newest episode that has aired
 *   mirror://source                                this source doesn't work: opens Streams, picks one not tried yet
 *
 * play always starts the first source, whatever Settings say about showing the list. An id= on a link comes back in the answer:
 *   adb shell dumpsys activity im.wills.mirror/.MainActivity status      one line: MIRROR {json}
 * Only ADB and the system can read that. The play and pause keys work in the player too.
 */
object Voice {
    /** [state]: working, done or failed. [note] says why it failed, in words that can be read out. */
    class Request(val uri: Uri) {
        val id: String? = uri.getQueryParameter("id")
        val what: String = uri.host.orEmpty()
        var state = "working"; private set
        var note = ""; private set
        /** Its player is on its way: from here on the player says how it goes. */
        var handed = false
        fun end(ok: Boolean, note: String = "") { if (state == "working") { state = if (ok) "done" else "failed"; this.note = note } }
    }

    /** What the player on screen offers. */
    class PlayerLink(val args: SourcesArgs, val state: () -> JSONObject, val play: (Boolean?) -> Unit, val otherSource: (Request) -> Unit)

    private class Problem(message: String) : Exception(message)

    private val inbox = Channel<Request>(Channel.CONFLATED)
    var request: Request? = null; private set
    var player: PlayerLink? = null

    fun isLink(uri: Uri?) = uri?.scheme == "mirror" && uri.isHierarchical

    fun send(uri: Uri) {
        request?.end(false, "Something else was asked for")
        request = Request(uri).also { inbox.trySend(it) }
    }

    /** Runs as long as Mirror is open. A new request takes over from one still under way. */
    suspend fun listen(nav: Nav) = inbox.receiveAsFlow().collectLatest { r ->
        try {
            when (r.what) {
                "play" -> play(nav, r)
                "source" -> (player ?: throw Problem("Nothing is playing in Mirror")).otherSource(r)
                else -> throw Problem("Mirror doesn't know this link")
            }
        } catch (e: CancellationException) { throw e
        } catch (e: Problem) { r.end(false, e.message!!)
        } catch (_: Exception) { r.end(false, "Mirror couldn't look that up. Is the internet working?") }
    }

    /** Called by the player (and Sources): how the request that opened it went. */
    fun report(ok: Boolean, note: String = "") { request?.takeIf { it.handed }?.end(ok, note) }

    private suspend fun play(nav: Nav, r: Request) {
        if (Addons.list.isEmpty()) throw Problem("Mirror has no addons to play from")
        val u = r.uri
        // everything is looked up first, so what's on carries on when there's nothing to play
        val item = find(u) ?: throw Problem("Mirror couldn't find that title")
        val d = Tmdb.details(item.type, item.id)
        val ep = if (item.type == "tv") pick(d, u.getQueryParameter("season")?.toIntOrNull(), u.getQueryParameter("episode")) else null
        val args = nav.sourcesArgs(item, d, ep, now = true)
        player?.takeIf { it.args.imdb == args.imdb && it.args.item?.key == args.item?.key && it.args.season == args.season && it.args.episode == args.episode }?.let {
            // already on (unless it's stuck: then it starts again)
            if (it.state().optString("state") in listOf("playing", "paused", "buffering")) { it.play(true); r.end(true, "Already playing"); return }
        }
        if (!nav.clear()) throw Problem("Mirror was busy")
        r.handed = true
        nav.push(Screen.Sources(args))
    }

    private suspend fun find(u: Uri): Item? {
        val type = when (u.getQueryParameter("type")) {
            "tv", "series" -> "tv"
            "movie", "film" -> "movie"
            else -> if (u.getQueryParameter("season") != null || u.getQueryParameter("episode") != null) "tv" else null
        }
        u.getQueryParameter("imdb")?.let { return Tmdb.byImdb(it) }
        u.getQueryParameter("tmdb")?.toIntOrNull()?.let { return Tmdb.details(type ?: throw Problem("A tmdb link needs a type"), it).item }
        val title = u.getQueryParameter("title")?.takeIf { plain(it).isNotEmpty() } ?: throw Problem("The link doesn't say what to play")
        val watched = Library.history().mapTo(HashSet()) { it.item.key }
        return best(Tmdb.titles(title, type), title, u.getQueryParameter("year"), watched)
    }

    /** The exact title first, then the right year, then something you've been watching; otherwise in TMDB's order. */
    internal fun best(found: List<Item>, title: String, year: String?, watched: Set<String>): Item? {
        val want = plain(title)
        return found.maxByOrNull { (if (plain(it.title) == want) 4 else 0) + (if (year != null && it.year == year) 2 else 0) + (if (it.key in watched) 1 else 0) }
    }

    /** "Grey's Anatomy" and "greys anatomy" are the same words. */
    internal fun plain(s: String) = java.text.Normalizer.normalize(s.lowercase().replace("&", " and "), java.text.Normalizer.Form.NFD)
        .filter { it.isLetterOrDigit() || it == ' ' }.split(' ').filter { it.isNotEmpty() }.joinToString(" ").removePrefix("the ")

    /** The episode asked for; none asked for: the one in progress, else the one after the last finished, else the first. */
    private suspend fun pick(d: Details, season: Int?, episode: String?): Episode {
        val id = d.item.id
        val numbers = d.seasons.map { it.number }.filter { it > 0 }.sorted()
        suspend fun ep(s: Int, n: Int) = if (s in numbers) Tmdb.season(id, s).firstOrNull { it.n == n } else null
        suspend fun first(s: Int?) = if (s != null && s in numbers) Tmdb.season(id, s).firstOrNull() else null
        val last = Library.lastEpisode(d.imdbId ?: d.item.title)
        val n = episode?.toIntOrNull()
        val got = when {
            episode == "latest" -> d.lastAired?.let { ep(it.first, it.second) }
            n != null -> ep(season ?: last?.season ?: 1, n)
            episode != null -> throw Problem("The link has an episode Mirror can't read")
            season != null -> first(season)
            last == null -> first(numbers.firstOrNull())
            !last.done -> ep(last.season, last.episode)
            else -> ep(last.season, last.episode + 1) ?: first(numbers.firstOrNull { it > last.season })
                ?: throw Problem("You've seen every episode of ${d.item.title} so far")
        } ?: throw Problem("Mirror couldn't find that episode of ${d.item.title}")
        if (got.airDate.isEmpty() || got.airDate > LocalDate.now().toString())
            throw Problem("${d.item.title} season ${got.season} episode ${got.n} " + if (got.airDate.isEmpty()) "hasn't aired yet" else "airs on ${got.airDate}")
        return got
    }

    // ---------- "this source isn't working" ----------
    private var triedFor = ""
    private val tried = ArrayList<Stream>()

    /** The same source, also when its addon makes a new address each time it's asked. */
    private fun same(a: Stream, b: Stream) = a.url == b.url || (a.addon == b.addon && a.name == b.name && a.title == b.title && a.size == b.size)

    /** [bad] doesn't work for the title [key]. */
    fun tried(key: String, bad: Stream) { if (triedFor != key) { triedFor = key; tried.clear() }; tried += bad }
    fun untried(l: List<Stream>) = l.filter { s -> tried.none { same(it, s) } }
    /** Everything has been tried: next time starts over. */
    fun forgetTried() { triedFor = ""; tried.clear() }

    /** The answer to dumpsys. Addresses of streams stay out of it: they can hold personal keys. */
    fun status(nav: Nav?, front: Boolean): String {
        val o = JSONObject().put("v", 1).put("front", front)
        o.put("screen", when (nav?.stack?.lastOrNull { !it.leaving }?.screen) {
            null -> "starting"; Screen.Home -> "home"; is Screen.Player -> "player"; is Screen.Sources -> "sources"; else -> "other"
        })
        player?.let { p ->
            val a = p.args
            o.put("player", p.state().put("title", a.title).put("type", a.type).put("imdb", a.imdb ?: "").apply {
                if (a.season > 0) put("season", a.season).put("episode", a.episode).put("name", a.sub)
            })
        }
        request?.let { r -> o.put("request", JSONObject().put("id", r.id ?: "").put("what", r.what).put("state", r.state).put("note", r.note)) }
        return "MIRROR $o"
    }

    internal suspend fun waitUntil(ms: Long, ok: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + ms
        while (!ok()) { if (SystemClock.uptimeMillis() > end) return false; kotlinx.coroutines.delay(30) }
        return true
    }
}
