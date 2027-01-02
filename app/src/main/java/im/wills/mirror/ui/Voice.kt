package im.wills.mirror.ui

import android.net.Uri
import android.os.SystemClock
import im.wills.mirror.data.Addons
import im.wills.mirror.data.Details
import im.wills.mirror.data.Episode
import im.wills.mirror.data.Genres
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.RowDef
import im.wills.mirror.data.RowPage
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Stream
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.Trailers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale

/**
 * Lets something outside Mirror (Will's voice control, over ADB) say what to play and see how it went. Nothing here shows
 * in Mirror or runs until a link arrives.
 *
 *   mirror://play?title=Bones&type=tv              the episode in progress, or the next one; a movie plays or resumes
 *   mirror://play?imdb=tt0460627&season=3&episode=4    (or tmdb=1911&type=tv, or title= with year=)
 *   mirror://play?title=Bones&episode=latest       the newest episode that has aired
 *   mirror://source                                this source doesn't work: opens Streams, picks one not tried yet
 *
 *   mirror://random                                something to watch, picked and played: type=movie or tv, genre=Comedy (or a
 *                                                  sub-genre such as Heist), from=library for something you've saved
 *   mirror://open?page=library                     home, explore, search, library, settings or addons
 *   mirror://open?title=Bones                      a title's page (named as for play); &page=episodes or trailer for those.
 *                                                  Without a title: the one that's playing or open
 *   mirror://open?person=Tom%20Hanks               a person's page
 *   mirror://library?do=add&title=Bones            or do=remove. Without a title: the one that's playing or open
 *   mirror://subtitles?lang=English                or off, on, next. Words narrow it down: lang=English%20SDH
 *   mirror://audio?lang=Japanese                   or next, or any words from the Audio panel: commentary, Dolby Digital
 *
 * play and random always start the first source, whatever Settings say about showing the list. An id= on a link comes back in the answer:
 *   adb shell dumpsys activity im.wills.mirror/.MainActivity status      one line: MIRROR {json}
 * Only ADB and the system can read that. The play and pause keys work in the player too.
 */
object Voice {
    /** [state]: working, done or failed. [note] says why it failed (or what was done), in words that can be read out. */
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
    class PlayerLink(val args: SourcesArgs, val state: () -> JSONObject, val play: (Boolean?) -> Unit, val otherSource: (Request) -> Unit,
                     /** The Subtitles ("subs") or Audio ("audio") panel's tracks, and choosing one. */
                     val tracks: (String) -> List<TrackOpt>, val select: (String, String) -> Unit)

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
                "random" -> random(nav, r)
                "open" -> open(nav, r)
                "library" -> library(nav, r)
                "subtitles" -> track(r, "subs")
                "audio" -> track(r, "audio")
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
        start(nav, r, item, d, ep)
    }

    private suspend fun start(nav: Nav, r: Request, item: Item, d: Details, ep: Episode?) {
        val args = nav.sourcesArgs(item, d, ep, now = true)
        player?.takeIf { it.args.imdb == args.imdb && it.args.item?.key == args.item?.key && it.args.season == args.season && it.args.episode == args.episode }?.let {
            // already on (unless it's stuck: then it starts again)
            if (it.state().optString("state") in listOf("playing", "paused", "buffering")) { it.play(true); r.end(true, "Already playing"); return }
        }
        if (!nav.clear()) throw Problem("Mirror was busy")
        r.handed = true
        nav.push(Screen.Sources(args))
    }

    // ---------- something at random ----------
    /** What random picked since Mirror opened, so asking again brings something else. */
    private val drawn = HashSet<String>()

    private suspend fun random(nav: Nav, r: Request) {
        if (Addons.list.isEmpty()) throw Problem("Mirror has no addons to play from")
        val type = typeOf(r.uri)
        val genre = r.uri.getQueryParameter("genre")?.takeIf { it.isNotBlank() }
        val library = when (r.uri.getQueryParameter("from")) { null -> false; "library" -> true; else -> throw Problem("Mirror can only pick from your Library, or from everything") }
        val all = when {
            library -> Library.saved.toList().filter { genre == null || it.genres.any { g -> genreKey(genre) in genreKey(g) } }
            genre != null -> { val defs = genreLists(genre, type); anyPage { Tmdb.explorePage(defs, it) } }
            else -> anyPage { Tmdb.trendingAllPage(it) }
        }.filter { !it.isPerson && (type == null || it.type == type) }
        if (all.isEmpty()) throw Problem(if (!library) "Mirror found nothing to pick from" else if (Library.saved.isEmpty()) "Your Library is empty" else "Nothing in your Library fits that")
        // new to you first, then what you've watched, then what random has already picked
        val watched = Library.history().mapTo(HashSet()) { it.item.key }
        val order = all.shuffled().sortedBy { (if (it.key in drawn) 2 else 0) + (if (it.key in watched) 1 else 0) }
        for (item in order.take(8)) {
            val d = Tmdb.details(item.type, item.id)
            if (notOut(d)) continue
            val ep = if (item.type == "tv") try { pick(d, null, null) } catch (_: Problem) { continue } else null
            drawn += item.key
            return start(nav, r, item, d, ep)
        }
        throw Problem("Mirror found nothing to pick from")
    }

    /** One of the first five pages; the first when that one is empty. */
    private suspend fun anyPage(page: suspend (Int) -> RowPage): List<Item> {
        val n = (1..5).random()
        return page(n).items.ifEmpty { if (n == 1) emptyList() else page(1).items }
    }

    /** TMDB says "Science Fiction" and "Sci-Fi & Fantasy", Explore says "Sci-Fi". */
    private fun genreKey(s: String) = plain(s.replace('-', ' ')).replace("science fiction", "sci fi").replace(" ", "")

    private fun genreLists(name: String, type: String?): List<RowDef> {
        val want = genreKey(name)
        for (g in Genres.all) if (genreKey(g.name) == want) return Genres.defs(g, 0, type ?: "all")
        for (g in Genres.all) { val n = g.subs.indexOfFirst { genreKey(it.name) == want }; if (n >= 0) return Genres.defs(g, Genres.sorts.size + n, type ?: "all") }
        throw Problem("Mirror has no genre called $name")
    }

    // ---------- pages ----------
    private suspend fun open(nav: Nav, r: Request) {
        val u = r.uri
        val page = u.getQueryParameter("page")
        val person = u.getQueryParameter("person")
        val to = when {
            person != null -> {
                val found = Tmdb.searchPage(person, 1).items.filter { it.isPerson }
                Screen.Person((found.firstOrNull { plain(it.title) == plain(person) } ?: found.firstOrNull() ?: throw Problem("Mirror couldn't find that person")).id, null)
            }
            page == "home" -> Screen.Home
            page == "explore" -> Screen.Browse("explore")
            page == "search" -> Screen.Search
            page == "library" -> Screen.Browse("saved")
            page == "settings" -> Screen.Settings
            page == "addons" -> Screen.Addons
            page == "episodes" -> subject(nav, u).let { if (it.type == "tv") Screen.Episodes(it) else throw Problem("${it.title} is a movie, it has no episodes") }
            page == "trailer" -> subject(nav, u).let { if (!Trailers.knownNone(it.type, it.id)) Screen.TrailerFull(it) else throw Problem("There's no trailer for ${it.title}") }
            page == null || page == "title" -> Screen.Details(subject(nav, u))
            else -> throw Problem("Mirror has no page called $page")
        }
        fun there() = nav.still && !nav.side.open && nav.top.screen.let { it == to || it is Screen.Details && to is Screen.Details && it.item.key == to.item.key }
        if (there()) return r.end(true, "Already open")
        if (!nav.clear()) throw Problem("Mirror was busy")
        if (to != Screen.Home) nav.push(to)
        if (!waitUntil(5000) { there() }) throw Problem("Mirror was busy")
        r.end(true)
    }

    /** The title a link names, or without one the title that's playing or open. */
    private suspend fun subject(nav: Nav, u: Uri): Item =
        if (names(u)) find(u) ?: throw Problem("Mirror couldn't find that title")
        else here(nav) ?: throw Problem("The link doesn't say which title, and none is open")

    private fun names(u: Uri) = listOf("title", "imdb", "tmdb").any { u.getQueryParameter(it) != null }

    private fun here(nav: Nav): Item? = player?.args?.item ?: when (val s = nav.stack.lastOrNull { !it.leaving }?.screen) {
        is Screen.Details -> s.item; is Screen.Episodes -> s.item; is Screen.TrailerFull -> s.item; is Screen.Sources -> s.args.item; else -> null
    }

    // ---------- Library ----------
    private suspend fun library(nav: Nav, r: Request) {
        val u = r.uri
        val add = when (u.getQueryParameter("do")) { "add" -> true; "remove" -> false; else -> throw Problem("The link doesn't say whether to add or remove") }
        // what to remove is looked for in the Library first: "Dune" is the Dune that's saved
        val title = u.getQueryParameter("title")
        val mine = if (add || title == null || u.getQueryParameter("imdb") != null || u.getQueryParameter("tmdb") != null) null else {
            val type = typeOf(u); val year = u.getQueryParameter("year")
            Library.saved.filter { plain(it.title) == plain(title) && (type == null || it.type == type) && (year == null || it.year == year) }
                .also { if (it.size > 1) throw Problem("Your Library has more than one $title: " + it.joinToString(" and ") { i -> (if (i.type == "tv") "the series" else "the movie") + " from ${i.year}" }) }.firstOrNull()
        }
        val item = mine ?: subject(nav, u)
        val has = Library.isSaved(item.type, item.id)
        if (has == add) return r.end(true, "${item.title} " + if (add) "was already in your Library" else "isn't in your Library")
        Library.toggleSaved(if (add) Tmdb.details(item.type, item.id).item else item)
        r.end(true, if (add) "Added ${item.title} to your Library" else "Removed ${item.title} from your Library")
    }

    // ---------- subtitles and audio ----------
    private suspend fun track(r: Request, kind: String) {
        val p = player ?: throw Problem("Nothing is playing in Mirror")
        val subs = kind == "subs"
        val want = r.uri.getQueryParameter("lang")?.trim()?.lowercase()?.ifEmpty { null } ?: if (subs) "on" else "next"
        if (!waitUntil(15_000) { p.state().optString("state") != "loading" }) throw Problem("The video hasn't started yet")
        if (p.state().optString("state") == "error") throw Problem("The video isn't playing")
        val off = subs && want == "off"
        // they're listed a moment after the picture starts
        if (!off) waitUntil(5000) { p.tracks(kind).any { it.id != "off" } }
        val all = p.tracks(kind)
        val to = if (off) all.firstOrNull { it.id == "off" } ?: throw Problem("The player isn't ready yet")
            else choose(all.filter { it.id != "off" }, want, subs)
        if (!to.selected) {
            p.select(kind, to.id)
            if (!waitUntil(4000) { p.tracks(kind).any { it.id == to.id && it.selected } }) throw Problem("The player didn't switch")
        }
        r.end(true, if (off) "Subtitles are off" else (if (subs) "Subtitles: " else "Audio: ") + to.label)
    }

    /** Said of tracks that aren't the plain one: those come last unless asked for. */
    private val SPECIAL = setOf("forced", "commentary", "sdh", "cc", "descriptive", "description", "signs", "songs")

    internal fun choose(l: List<TrackOpt>, want: String, subs: Boolean): TrackOpt {
        val what = if (subs) "subtitles" else "audio"
        if (l.isEmpty()) throw Problem(if (subs) "This source has no subtitles" else "The player lists no audio tracks")
        val now = l.indexOfFirst { it.selected }
        if (want == "next") return if (l.size == 1 && now == 0) throw Problem(if (subs) "These are the only subtitles" else "This is the only audio track") else l[(now + 1) % l.size]
        fun words(s: String) = plain(s.replace(Regex("[^\\p{L}\\p{N}.']"), " ")).split(' ').filter { it.isNotEmpty() }.toSet()
        fun named(w: String): TrackOpt? {
            // a language code will do too
            val asked = words(if (w.length in 2..3) Locale.forLanguageTag(w).getDisplayLanguage(Locale.ENGLISH).ifEmpty { w } else w)
            return l.map { it to words("${it.label} ${it.detail} ${it.lang}") }.filter { asked.isNotEmpty() && it.second.containsAll(asked) }
                .minByOrNull { (t, has) -> has.count { it in SPECIAL && it !in asked } * 2 + if (t.selected) 0 else 1 }?.first
        }
        if (subs && want == "on") return l.getOrNull(now) ?: named(Settings.subLang.value.takeIf { it != "off" } ?: "en") ?: l[0]
        return named(want) ?: throw Problem("This source has no ${want.replaceFirstChar { it.uppercase() }} $what, only " + l.map { it.lang.ifEmpty { it.label } }.distinct().take(8).joinToString(", "))
    }

    private fun typeOf(u: Uri) = when (u.getQueryParameter("type")) { "tv", "series" -> "tv"; "movie", "film" -> "movie"; else -> null }

    private suspend fun find(u: Uri): Item? {
        val type = typeOf(u) ?: if (u.getQueryParameter("season") != null || u.getQueryParameter("episode") != null) "tv" else null
        u.getQueryParameter("imdb")?.let { return Tmdb.byImdb(it) }
        u.getQueryParameter("tmdb")?.toIntOrNull()?.let { return Tmdb.details(type ?: throw Problem("A tmdb link needs a type"), it).item }
        val title = u.getQueryParameter("title")?.takeIf { plain(it).isNotEmpty() } ?: throw Problem("The link doesn't say which title")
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
        val on = nav?.stack?.lastOrNull { !it.leaving }?.screen
        o.put("screen", when (on) {
            null -> "starting"; Screen.Home -> "home"; is Screen.Player -> "player"; is Screen.Sources -> "sources"
            is Screen.Browse -> if (on.section == "saved") "library" else on.section
            Screen.Search -> "search"; Screen.Settings -> "settings"; Screen.Addons -> "addons"; is Screen.Person -> "person"
            is Screen.Details -> "title"; is Screen.Episodes -> "episodes"; is Screen.TrailerFull -> "trailer"
        })
        // the title that page is about
        if (player == null) nav?.let(::here)?.let { o.put("title", it.title).put("type", it.type).put("year", it.year) }
        player?.let { p ->
            val a = p.args
            o.put("player", p.state().put("title", a.title).put("type", a.type).put("imdb", a.imdb ?: "").apply {
                for ((k, name) in listOf("subs" to "subtitles", "audio" to "audio")) put(name, p.tracks(k).firstOrNull { it.selected }?.label ?: "")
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
