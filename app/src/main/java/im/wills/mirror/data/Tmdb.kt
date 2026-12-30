package im.wills.mirror.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

// Port of the web app's src/api.js. Every TMDB call the app makes is in this file.

private const val API = "https://api.themoviedb.org/3"
private const val IMG = "https://image.tmdb.org/t/p/"

/** Max resolution only: every image in the app is TMDB "original". */
fun img(path: String?): String? = if (path.isNullOrEmpty()) null else if (path.startsWith("http")) path else IMG + "original" + path

/** One shape for every poster / card in the app. */
data class Item(
    val id: Int,
    val type: String, // "movie" | "tv"
    val title: String,
    val year: String,
    val overview: String,
    val poster: String?,
    val backdrop: String?,
    val rating: Double,
    val genres: List<String>,
    val genreIds: List<Int>,
    val popularity: Double = 0.0,
    /** Full release / first-air date (yyyy-mm-dd), "" when TMDB has none. */
    val release: String = "",
    /** TMDB's own adult (pornography) flag. */
    val adult: Boolean = false,
    /** Original language (ISO 639-1), for the anime filter. */
    val lang: String = "",
    /** Search results: a person (profile in poster). */
    val isPerson: Boolean = false,
) {
    val key get() = "$type:$id"
}

/** Cast shown on Cast & details: 30 (5 pages of 6). Photos load a page at a time, so more costs nothing up front. */
const val CAST_MAX = 30

data class CastMember(val id: Int, val name: String, val role: String, val photo: String?)
data class Season(val id: Int, val number: Int, val name: String)
data class Episode(val n: Int, val season: Int, val name: String, val still: String?, val overview: String, val runtime: Int, val airDate: String = "", val vote: Double = 0.0)

data class Details(
    val item: Item,
    val tagline: String,
    val runtime: Int,
    val cert: String,
    val logo: String?,
    val seasonCount: Int,
    val lastYear: String,
    val status: String,
    val language: String,
    val cast: List<CastMember>,
    val directors: List<String>,
    /** The director(s), or a series' creators, shown first in the cast row. */
    val leads: List<CastMember> = emptyList(),
    val writers: List<String>,
    val similar: List<Item>,
    val seasons: List<Season>,
    val imdbId: String?,
    /** Series: season and episode number of the newest episode that has aired. */
    val lastAired: Pair<Int, Int>? = null,
)

/** Rating texts ("7.8", "93%", "74", "7.6"); null where a source has none. */
/** [ok] false: Cinemeta couldn't be reached; the result isn't kept, so the title is asked again later. */
data class Ratings(val imdb: String? = null, val tmdb: String? = null, val ok: Boolean = true)

data class Person(
    val id: Int, val name: String, val bio: String, val born: String, val died: String, val place: String,
    val department: String, val profile: String?, val backdrop: String?, val knownFor: List<Item>, val credits: List<Item>,
)

/** A catalog row (Explore). */
data class RowDef(val id: String, val title: String, val path: String, val type: String, val params: Map<String, String> = emptyMap(), val group: String = "")
data class RowPage(val items: List<Item>, val page: Int, val totalPages: Int)

object Tmdb {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // the default lets only 5 images load at once, so the one you're looking at queued behind those being readied
        .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 24 })
        .build()

    /** TMDB's lists and pages also stay on the box for as long as TMDB says they're good, so they open at once next time. */
    private val api: OkHttpClient by lazy {
        val dir = runCatching { im.wills.mirror.ui.Images.app.cacheDir.resolve("api") }.getOrNull()
        if (dir == null) http else http.newBuilder().cache(okhttp3.Cache(dir, 20L * 1024 * 1024)).build()
    }
    fun clearApiCache() { runCatching { api.cache?.evictAll() } }

    private val scope = CoroutineScope(SupervisorJob() + Quiet.io)
    private val isV4 = TMDB_KEY.startsWith("eyJ")
    /** TMDB JSON, kept in memory for the session but bounded (oldest dropped first). */
    private val cache = lru<String, Deferred<JSONObject>>(160)

    /** A small synchronized LRU map. */
    private fun <K, V> lru(max: Int): MutableMap<K, V> = java.util.Collections.synchronizedMap(object : LinkedHashMap<K, V>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
    })

    /** Memory is low: drop the JSON kept for revisits (the disk-cached images stay). */
    fun trim() { cache.clear() }

    suspend fun get(path: String, params: Map<String, String> = emptyMap(), store: Boolean = true): JSONObject {
        val b = (API + path).toHttpUrl().newBuilder()
        if (!isV4) b.addQueryParameter("api_key", TMDB_KEY)
        b.addQueryParameter("language", "en-GB")
        b.addQueryParameter("include_adult", "false")
        for ((k, v) in params) b.setQueryParameter(k, v)
        // Settings > Content > Anime hidden: discover lists leave out TMDB's "anime" keyword at the source, so pages stay full
        if (Settings.hideAnime.value && path.startsWith("/discover") && params["with_original_language"] != "ja") b.setQueryParameter("without_keywords", "210024")
        val url = b.build()
        val key = url.toString()
        if (!store) return withContext(Dispatchers.IO) {
            val req = Request.Builder().url(url).apply { if (isV4) header("Authorization", "Bearer $TMDB_KEY") }.build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw RuntimeException("TMDB ${r.code}")
                JSONObject(r.body.string())
            }
        }
        val d = synchronized(cache) { cache.getOrPut(key) {
            scope.async {
                val req = Request.Builder().url(url).apply { if (isV4) header("Authorization", "Bearer $TMDB_KEY") }.build()
                api.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw RuntimeException("TMDB ${r.code}")
                    JSONObject(r.body.string())
                }
            }
        } }
        return try {
            d.await()
        } catch (e: Throwable) {
            synchronized(cache) { if (cache[key] === d) cache.remove(key) }
            throw e
        }
    }

    /** Whether TMDB answers right now, whatever is kept on the box. Not knowing within 5 s counts as yes: a slow connection isn't none. */
    suspend fun reachable(): Boolean {
        val d = scope.async {
            val req = Request.Builder().url("$API/configuration" + if (isV4) "" else "?api_key=$TMDB_KEY").apply { if (isV4) header("Authorization", "Bearer $TMDB_KEY") }.build()
            // any answer will do; only a connection that can't be made means no
            try { http.newCall(req).execute().close(); true } catch (_: java.io.IOException) { false }
        }
        return kotlinx.coroutines.withTimeoutOrNull(5000) { d.await() } ?: true
    }

    /** Settings > About > Loading times: how long this box and its connection take for each thing Mirror asks for, nothing from a cache. */
    suspend fun loadTimes(line: (String) -> Unit) {
        val plain = http.newBuilder().cache(null).build()
        suspend fun time(url: String): Pair<Long, Int> = withContext(Dispatchers.IO) {
            val b = url.toHttpUrl().newBuilder().apply { if (!isV4 && url.startsWith(API)) addQueryParameter("api_key", TMDB_KEY) }.build()
            val req = Request.Builder().url(b).apply { if (isV4 && url.startsWith(API)) header("Authorization", "Bearer $TMDB_KEY") }.build()
            val t = System.nanoTime()
            val n = plain.newCall(req).execute().use { r -> if (!r.isSuccessful) throw RuntimeException("TMDB ${r.code}"); r.body.bytes().size }
            (System.nanoTime() - t) / 1_000_000 to n
        }
        suspend fun report(name: String, urls: List<String>) {
            val r = urls.mapNotNull { runCatching { time(it) }.getOrNull() }
            if (r.isEmpty()) { line("$name: no answer"); return }
            val ms = r.map { it.first }.sorted()
            line("$name: usually ${ms[ms.size / 2]} ms, slowest ${ms.last()} ms, ${r.sumOf { it.second } / r.size / 1024} KB")
        }
        suspend fun together(name: String, urls: List<String>) {
            val t = System.nanoTime()
            val ok = coroutineScope { urls.map { u -> async { runCatching { time(u) }.isSuccess } }.awaitAll() }.count { it }
            line("$name: ${(System.nanoTime() - t) / 1_000_000} ms for all $ok")
        }
        val page = (3..12).random()
        report("First connection to TMDB", listOf("$API/configuration"))
        report("A page of a list (Home, Explore)", (0..5).map { "$API/discover/movie?with_genres=${listOf(28, 35, 18, 53, 27, 12)[it]}&page=$page" })
        val l = home().ifEmpty { return }.shuffled()
        report("A title's details", l.take(6).map { "$API/${it.type}/${it.id}?append_to_response=credits,images,recommendations,similar,external_ids" })
        report("A title's logo name", l.take(6).map { "$API/${it.type}/${it.id}/images?include_image_language=en,null" })
        val e = explorePage(Genres.defs(Genres.all[(Genres.all.indices).random()], 0, "all"), page).items
        report("One small poster", e.take(5).mapNotNull { img(it.poster)?.replace("/original/", "/w185/") })
        together("A page of 12 posters at once", e.drop(5).take(12).mapNotNull { img(it.poster)?.replace("/original/", "/w185/") })
        report("Small artwork (the quick one)", e.drop(17).take(4).mapNotNull { img(it.backdrop)?.replace("/original/", "/w300/") })
        report("Full screen artwork", l.drop(6).take(3).mapNotNull { img(it.backdrop) })
        line("Finished.")
    }

    private var genreMap: Map<Int, String>? = null
    private suspend fun genres(): Map<Int, String> {
        genreMap?.let { return it }
        val (m, t) = coroutineScope {
            listOf(async { get("/genre/movie/list") }, async { get("/genre/tv/list") }).awaitAll()
        }
        val out = HashMap<Int, String>()
        for (o in listOf(m, t)) o.optJSONArray("genres")?.forEachObj { out[it.getInt("id")] = it.optString("name") }
        genreMap = out
        return out
    }

    private fun year(d: String?) = if (d.isNullOrEmpty()) "" else d.take(4)

    fun normalize(x: JSONObject, type: String?, genres: Map<Int, String>? = null): Item {
        val t = x.optStr("media_type") ?: type ?: "movie"
        val ids = x.optJSONArray("genre_ids")?.ints() ?: emptyList()
        return Item(
            id = x.getInt("id"),
            type = t,
            title = x.optStr("title") ?: x.optStr("name") ?: "",
            year = year(x.optStr("release_date") ?: x.optStr("first_air_date")),
            overview = x.optStr("overview") ?: "",
            poster = x.optStr("poster_path"),
            backdrop = x.optStr("backdrop_path"),
            rating = x.optDouble("vote_average", 0.0).let { if (it.isNaN()) 0.0 else it },
            genres = if (genres != null) ids.mapNotNull { genres[it] }.take(3) else emptyList(),
            genreIds = ids,
            popularity = x.optDouble("popularity", 0.0).let { if (it.isNaN()) 0.0 else it },
            release = x.optStr("release_date") ?: x.optStr("first_air_date") ?: "",
            adult = x.optBoolean("adult", false),
            lang = x.optStr("original_language") ?: "",
        )
    }

    /** Anime: Japanese-language animation. */
    fun anime(it: Item) = 16 in it.genreIds && it.lang == "ja"

    /** First row of a browse section ("Trending"): poster and backdrop required, no people, up to 18. */
    private suspend fun trending(path: String, type: String): List<Item> = coroutineScope {
        val g = async { genres() }
        val d = get(path)
        val gm = g.await()
        val out = ArrayList<Item>()
        d.optJSONArray("results")?.forEachObj { x ->
            if (x.optStr("poster_path") != null && x.optStr("backdrop_path") != null && (x.optStr("media_type") ?: type) != "person") out += normalize(x, type, gm)
        }
        out.take(18)
    }

    @Volatile private var homeCache: List<Item>? = null
    fun peekHome() = homeCache

    /** Home's row: trending movies and series this week, interleaved (movie, series, movie, series...). */
    suspend fun home(): List<Item> {
        homeCache?.let { return it }
        val (a, b) = coroutineScope {
            listOf(async { trending("/trending/movie/week", "movie") }, async { trending("/trending/tv/week", "tv") }).awaitAll()
        }
        val out = ArrayList<Item>()
        val seen = HashSet<String>()
        for (i in 0 until maxOf(a.size, b.size)) {
            for (it in listOf(a.getOrNull(i), b.getOrNull(i))) {
                if (it == null || !seen.add(it.key)) continue
                out += it
            }
        }
        val shown = screen(out)
        homeCache = shown
        return shown
    }

    // Title logo (transparent PNG): English first, then highest vote, no SVG. null when TMDB has none.
    private val logoCache = ConcurrentHashMap<String, Optional>()
    private class Optional(val v: String?)

    /** Whether the logo lookup for this item has finished (the web app's peekLogo !== undefined). */
    fun logoKnown(it: Item): Boolean = logoCache.containsKey(it.key)
    /** The cached logo path, null when unknown or none. */
    fun cachedLogo(it: Item): String? = logoCache[it.key]?.v

    suspend fun logo(type: String, id: Int): String? {
        val k = "$type:$id"
        logoCache[k]?.let { return it.v }
        val d = get("/$type/$id/images", mapOf("include_image_language" to "en,null"))
        val p = pickLogo(d.optJSONArray("logos"))
        logoCache[k] = Optional(p)
        return p
    }

    private fun pickLogo(arr: JSONArray?): String? {
        val logos = ArrayList<JSONObject>()
        arr?.forEachObj { l -> val f = l.optStr("file_path"); if (f != null && !f.endsWith(".svg")) logos += l }
        val sorted = logos.sortedWith(compareByDescending<JSONObject> { if (it.optStr("iso_639_1") == "en") 1 else 0 }.thenByDescending { it.optDouble("vote_average", 0.0) })
        return sorted.firstOrNull()?.optStr("file_path")
    }

    private fun certification(d: JSONObject, type: String): String {
        try {
            if (type == "movie") {
                val res = d.optJSONObject("release_dates")?.optJSONArray("results")
                for (c in listOf("US")) {
                    val r = res?.findObj { it.optString("iso_3166_1") == c } ?: continue
                    val rd = r.optJSONArray("release_dates")?.findObj { !it.optStr("certification").isNullOrEmpty() }
                    val cert = rd?.optStr("certification")
                    if (!cert.isNullOrEmpty()) return cert
                }
            } else {
                val res = d.optJSONObject("content_ratings")?.optJSONArray("results")
                for (c in listOf("US")) {
                    val r = res?.findObj { it.optString("iso_3166_1") == c }
                    val rating = r?.optStr("rating")
                    if (!rating.isNullOrEmpty()) return rating
                }
            }
        } catch (_: Exception) {
        }
        return ""
    }

    private val detailsCache = lru<String, Details>(80)
    fun peekDetails(type: String, id: Int) = detailsCache["$type:$id"]

    suspend fun details(type: String, id: Int): Details {
        detailsCache["$type:$id"]?.let { return it }
        val append = if (type == "movie") "credits,images,recommendations,similar,release_dates,external_ids,videos" else "credits,aggregate_credits,images,recommendations,similar,content_ratings,external_ids,videos"
        val d = get("/$type/$id", mapOf("append_to_response" to append, "include_image_language" to "en,null", "include_video_language" to "en,null"))
        // the trailers ride along with the details, so Details knows at once whether to show its Trailer button
        d.optJSONObject("videos")?.let { Trailers.noteVideos(type, id, it.optJSONArray("results")) }
        val base = normalize(d, type)
        val gs = ArrayList<String>(); val gids = ArrayList<Int>()
        d.optJSONArray("genres")?.forEachObj { gs += it.optString("name"); gids += it.getInt("id") }
        val credits = d.optJSONObject("credits")
        val crew = ArrayList<JSONObject>(); credits?.optJSONArray("crew")?.forEachObj { crew += it }
        val cast = ArrayList<CastMember>()
        // Series: the whole run's cast (aggregate_credits). "credits" only has the latest season's regulars, which is
        // empty for anthologies like Black Mirror. Billed order; people with a photo first, topped up with the rest.
        val all = ArrayList<CastMember>()
        d.optJSONObject("aggregate_credits")?.optJSONArray("cast")?.forEachObj { c ->
            val role = c.optJSONArray("roles")?.optJSONObject(0)?.optString("character").orEmpty()
            all += CastMember(c.getInt("id"), c.optString("name").ifEmpty { c.optString("original_name") }, role, c.optStr("profile_path"))
        }
        if (all.isEmpty()) credits?.optJSONArray("cast")?.forEachObj { c -> all += CastMember(c.getInt("id"), c.optString("name").ifEmpty { c.optString("original_name") }, c.optString("character"), c.optStr("profile_path")) }
        cast += all.filter { it.photo != null }.take(CAST_MAX)
        if (cast.size < CAST_MAX) cast += all.filter { it.photo == null && it.name.isNotEmpty() }.take(CAST_MAX - cast.size)
        // Will (round 17): the director(s) lead the cast row (series: their creators), split off by a thin line
        val leads = ArrayList<CastMember>()
        if (type == "movie") crew.filter { it.optString("job") == "Director" }.forEach { c -> if (leads.none { it.id == c.getInt("id") }) leads += CastMember(c.getInt("id"), c.optString("name"), "Director", c.optStr("profile_path")) }
        else d.optJSONArray("created_by")?.forEachObj { c -> leads += CastMember(c.getInt("id"), c.optString("name"), "Creator", c.optStr("profile_path")) }
        val directors = leads.map { it.name }
        val writers = crew.filter { it.optString("department") == "Writing" }.map { it.optString("name") }.distinct().take(3)
        val allSeasons = ArrayList<Season>(); val seasons = ArrayList<Season>()
        d.optJSONArray("seasons")?.forEachObj { x ->
            val sn = Season(x.optInt("id"), x.optInt("season_number"), x.optString("name"))
            allSeasons += sn
            if (sn.number > 0 && x.optInt("episode_count") > 0) seasons += sn
        }
        val det = Details(
            item = base.copy(genres = gs, genreIds = gids),
            tagline = d.optStr("tagline") ?: "",
            runtime = if (type == "movie") d.optInt("runtime", 0) else d.optJSONArray("episode_run_time")?.let { if (it.length() > 0) it.optInt(0) else 0 } ?: 0,
            cert = certification(d, type),
            logo = pickLogo(d.optJSONObject("images")?.optJSONArray("logos")),
            seasonCount = d.optInt("number_of_seasons", 0),
            lastYear = year(d.optStr("last_air_date")),
            status = d.optStr("status") ?: "",
            language = d.optJSONArray("spoken_languages")?.optJSONObject(0)?.optStr("english_name") ?: "",
            cast = cast,
            directors = directors,
            leads = leads.take(4),
            writers = writers,
            similar = pickMoreLike(d, type, genres()),
            seasons = if (seasons.isNotEmpty()) seasons else allSeasons,
            imdbId = d.optStr("imdb_id") ?: d.optJSONObject("external_ids")?.optStr("imdb_id"),
            lastAired = d.optJSONObject("last_episode_to_air")?.let { e -> (e.optInt("season_number") to e.optInt("episode_number")).takeIf { it.first > 0 && it.second > 0 } },
        )
        val det2 = det.copy(similar = quickScreen(det.similar))
        val out = if (det2.similar.size < 8) det2.copy(similar = quickScreen(moreLikeFallback(det2, type, det2.similar))) else det2
        detailsCache["$type:$id"] = out
        if (out.logo != null) logoCache.putIfAbsent("$type:$id", Optional(out.logo))
        return out
    }

    // More like this: recommendations first, similar only as fallback, artwork required, minimum votes relaxed if
    // short, scored by source rank, shared genres, votes, popularity and rating; talk/news/reality/soap/kids
    // penalised on series, animation penalised unless the title is animation. Up to 16.
    private val BAD_TV = setOf(10767, 10763, 10764, 10766, 10762)
    private class Cand(val x: JSONObject, var source: String, var rank: Int)

    private fun pickMoreLike(d: JSONObject, type: String, g: Map<Int, String>): List<Item> {
        val mine = HashSet<Int>(); d.optJSONArray("genres")?.forEachObj { mine += it.getInt("id") }
        val mineAnim = 16 in mine || 10762 in mine
        val minVotes = if (type == "movie") 300 else 80
        val pool = LinkedHashMap<Int, Cand>()
        fun add(x: JSONObject, source: String, rank: Int) {
            if (x.optInt("id") == d.optInt("id") || x.optStr("backdrop_path") == null || x.optStr("poster_path") == null) return
            val prev = pool[x.getInt("id")]
            if (prev != null) { if (source == "rec" && prev.source != "rec") { prev.source = "rec"; prev.rank = rank }; return }
            pool[x.getInt("id")] = Cand(x, source, rank)
        }
        d.optJSONObject("recommendations")?.optJSONArray("results")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { add(it, "rec", i) } }
        d.optJSONObject("similar")?.optJSONArray("results")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { add(it, "sim", i) } }
        fun score(c: Cand): Double {
            val gi = c.x.optJSONArray("genre_ids")?.ints() ?: emptyList()
            val shared = gi.count { it in mine }
            val overlap = if (mine.isNotEmpty()) shared.toDouble() / mine.size else 0.0
            var s = if (c.source == "rec") 3.2 - minOf(c.rank, 20) * 0.06 else 0.6 - minOf(c.rank, 20) * 0.02
            s += overlap * 1.6
            s += kotlin.math.log10(1.0 + c.x.optInt("vote_count", 0)) * 0.35
            s += kotlin.math.log10(1.0 + c.x.optDouble("popularity", 0.0)) * 0.25
            s += maxOf(0.0, c.x.optDouble("vote_average", 0.0) - 5) * 0.12
            if (type == "tv" && gi.any { it in BAD_TV }) s -= 3
            if (!mineAnim && (16 in gi || 10762 in gi)) s -= 2.5
            return s
        }
        val all = pool.values.toList()
        fun ok(c: Cand, votes: Int) = c.x.optInt("vote_count", 0) >= votes && c.x.optDouble("vote_average", 0.0) >= 5
        var chosen = all.filter { ok(it, minVotes) }
        if (chosen.size < 8) chosen = all.filter { ok(it, Math.round(minVotes / 4f)) }
        if (chosen.size < 6) chosen = all.filter { it.x.optInt("vote_count", 0) >= 10 }
        return chosen.sortedByDescending { score(it) }.take(16).map { normalize(it.x, type, g) }
    }

    /** If the list is short (niche titles), top up with popular titles sharing the main genre. */
    private suspend fun moreLikeFallback(d: Details, type: String, have: List<Item>): List<Item> {
        if (have.size >= 8) return have
        val gid = d.item.genreIds.firstOrNull() ?: return have
        return try {
            val r = get("/discover/$type", mapOf("with_genres" to gid.toString(), "sort_by" to "popularity.desc", "vote_count.gte" to (if (type == "movie") "300" else "80")))
            val seen = HashSet(have.map { it.id } + d.item.id)
            val anim = 16 in d.item.genreIds
            val g = genres()
            val extra = ArrayList<Item>()
            r.optJSONArray("results")?.forEachObj { x ->
                val gi = x.optJSONArray("genre_ids")?.ints() ?: emptyList()
                if (x.optStr("backdrop_path") != null && x.optStr("poster_path") != null && x.getInt("id") !in seen && (anim || 16 !in gi)) extra += normalize(x, type, g)
            }
            (have + extra).take(16)
        } catch (e: Exception) { have }
    }

    private val seasonCache = object : LinkedHashMap<String, List<Episode>>(16, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<Episode>>) = size > 12
    }

    /** A season's episodes, parsed off the main thread (some seasons have well over a thousand). */
    suspend fun season(tvId: Int, n: Int): List<Episode> = synchronized(seasonCache) { seasonCache["$tvId:$n"] } ?: io {
        val d = get("/tv/$tvId/season/$n")
        val out = ArrayList<Episode>()
        d.optJSONArray("episodes")?.forEachObj { e ->
            out += Episode(e.optInt("episode_number"), e.optInt("season_number"), e.optString("name"), e.optStr("still_path"), e.optStr("overview") ?: "", e.optInt("runtime", 0), e.optStr("air_date") ?: "", e.optDouble("vote_average", 0.0))
        }
        synchronized(seasonCache) { seasonCache["$tvId:$n"] = out }
        out
    }

    // ---------- Catalogs (Explore rows) ----------
    private val G_MOVIE = listOf("Action" to 28, "Comedy" to 35, "Sci-Fi" to 878, "Thriller" to 53, "Horror" to 27, "Drama" to 18, "Animation" to 16, "Crime" to 80, "Romance" to 10749, "Documentary" to 99, "Adventure" to 12, "Fantasy" to 14)
    private val G_TV = listOf("Drama" to 18, "Comedy" to 35, "Crime" to 80, "Sci-Fi & Fantasy" to 10765, "Mystery" to 9648, "Animation" to 16, "Action & Adventure" to 10759, "Documentary" to 99, "Reality" to 10764, "Family" to 10751)

    fun catalogRows(section: String): List<RowDef> {
        val gb = mapOf("region" to "US")
        return if (section == "movie") listOf(
            RowDef("trending", "Trending", "/trending/movie/week", "movie"),
            RowDef("popular", "Popular", "/movie/popular", "movie", gb),
            RowDef("top", "Top rated", "/movie/top_rated", "movie", gb),
            RowDef("now", "In cinemas", "/movie/now_playing", "movie", gb),
            RowDef("upcoming", "Upcoming", "/movie/upcoming", "movie", gb),
        ) + G_MOVIE.map { (n, id) -> RowDef("g$id", n, "/discover/movie", "movie", mapOf("with_genres" to "$id", "sort_by" to "popularity.desc", "vote_count.gte" to "50")) }
        else listOf(
            RowDef("trending", "Trending", "/trending/tv/week", "tv"),
            RowDef("popular", "Popular", "/tv/popular", "tv"),
            RowDef("top", "Top rated", "/tv/top_rated", "tv"),
            RowDef("air", "On the air", "/tv/on_the_air", "tv"),
            RowDef("today", "Airing today", "/tv/airing_today", "tv"),
        ) + G_TV.map { (n, id) -> RowDef("g$id", n, "/discover/tv", "tv", mapOf("with_genres" to "$id", "sort_by" to "popularity.desc", "vote_count.gte" to "30")) }
    }

    private fun usable(x: JSONObject, type: String?) = x.optStr("poster_path") != null && x.optStr("backdrop_path") != null && (x.optStr("media_type") ?: type) != "person"

    suspend fun rowPage(def: RowDef, page: Int): RowPage {
        val g = genres()
        val d = get(def.path, def.params + ("page" to page.toString()))
        val items = ArrayList<Item>()
        d.optJSONArray("results")?.forEachObj { x -> if (usable(x, def.type)) items += normalize(x, def.type, g) }
        return RowPage(screen(items, keepUnreleased = def.id == "upcoming", keepAnime = def.params["with_original_language"] == "ja"), page, minOf(d.optInt("total_pages", 1), Endless.MAX_PAGE))
    }


    // ---------- Explore (round 16): genre and sub-genre lists, see Genres.kt ----------
    /** One TMDB page of a list (and genre); All interleaves the movie and series pages (by popularity, like Home). */
    suspend fun explorePage(defs: List<RowDef>, page: Int): RowPage = coroutineScope {
        if (defs.isEmpty()) return@coroutineScope RowPage(emptyList(), page, 0)
        val pages = defs.map { d -> async { runCatching { rowPage(d, page) }.getOrNull() } }.map { it.await() }
        if (pages.all { it == null }) throw java.io.IOException("explore")
        val ok = pages.filterNotNull()
        val out = ArrayList<Item>()
        val seen = HashSet<String>()
        val n = ok.maxOf { it.items.size }
        for (i in 0 until n) for (p in ok) p.items.getOrNull(i)?.let { if (seen.add(it.key)) out += it }
        RowPage(out, page, ok.maxOf { it.totalPages })
    }

    /** The title a list opens on, from its first page alone: no content lookups, so dozens of lists can be asked. */
    suspend fun exploreHead(defs: List<RowDef>): Item? {
        val g = genres()
        for (def in defs) {
            val d = runCatching { get(def.path, def.params + ("page" to "1")) }.getOrNull() ?: continue
            val items = ArrayList<Item>()
            d.optJSONArray("results")?.forEachObj { x -> if (usable(x, def.type)) items += normalize(x, def.type, g) }
            quickScreen(items).firstOrNull { it.backdrop != null }?.let { return it }
        }
        return null
    }

    /** Explore's info line for a title, built whole (year, runtime, rating, IMDb) so it appears in one piece. */
    class Info(val parts: List<String>, val ratings: Ratings?)
    private val infoCache = object : LinkedHashMap<String, Info>(64, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Info>) = size > 200
    }
    fun peekInfo(it: Item): Info? = synchronized(infoCache) { infoCache[it.key] }
    private val infoGate = kotlinx.coroutines.sync.Semaphore(4)
    /** Builds the info line (details + ratings) for a whole page of titles at once, 4 at a time, so moving across it never waits. */
    suspend fun warmInfo(items: List<Item>) = coroutineScope {
        items.filter { !it.isPerson && peekInfo(it) == null }.map { x -> async { infoGate.withPermit { runCatching { info(x) } } } }.awaitAll()
    }
    suspend fun info(it: Item): Info {
        peekInfo(it)?.let { return it }
        val dt = runCatching { details(it.type, it.id) }.getOrNull()
        // TMDB's score from the title's own page when the list didn't carry one (Library and history items, new titles)
        val vote = dt?.item?.rating?.takeIf { v -> v > 0 } ?: it.rating
        val r = if (dt != null) ratings(dt.imdbId, vote, it.type) else null
        val runtime = dt?.runtime?.takeIf { r2 -> r2 > 0 }?.let { m -> if (m >= 60) ("${m / 60}h " + (if (m % 60 != 0) "${m % 60}m" else "")).trim() else "${m}m" }
        val inf = Info(listOfNotNull(it.year.ifEmpty { null }, runtime, dt?.cert?.ifEmpty { null }), r)
        if (dt != null && r?.ok != false) synchronized(infoCache) { infoCache[it.key] = inf }
        return inf
    }

    // ---------- Content filters (Settings > Content) ----------
    // Explicit = films known for real or near-pornographic sex, not ordinary R / 18 films. A title counts when:
    //  - TMDB marks it adult (pornography; TMDB already leaves these out of lists, this catches the rest), or
    //  - its US certification is NC-17 or X, or its UK one is R18, or its French theatrical one is 18, or
    //  - TMDB tags it "softcore" or "unsimulated sex".
    // Series only use the adult flag and the two tags (TV ratings don't separate sex from violence).
    private val explicitCache = lru<String, Boolean>(9000)
    private val explicitGate = kotlinx.coroutines.sync.Semaphore(12)
    private val EXPLICIT_TAGS = setOf(155477, 282903)

    /** Answers from earlier days (see [CheckStore]). */
    internal fun knownCheck(key: String, bad: Boolean, home: Boolean?) {
        explicitCache[key] = bad
        if (home != null) digitalCache[key] = home
    }

    // Not out on digital (Settings > Content): a film counts as out once any country has a digital, physical or
    // TV release dated today or earlier on TMDB. Only films from the last 9 months are checked: older ones are
    // taken as out (smaller films often have no home-release dates entered at all). Series are out once aired.
    private val digitalCache = lru<String, Boolean>(9000)
    private const val DIGITAL_DAYS = 270L
    private fun recentFilm(it: Item) = it.type == "movie" && !it.isPerson && it.release.isNotEmpty() &&
        it.release > java.time.LocalDate.now().minusDays(DIGITAL_DAYS).toString()

    /** true when the film is known to have no home release yet (needs [explicit]'s lookup first, or [notDigital]). */
    private fun knownNotDigital(it: Item) = recentFilm(it) && digitalCache[it.key] == false
    suspend fun notDigital(it: Item): Boolean {
        if (!recentFilm(it)) return false
        digitalCache[it.key]?.let { v -> return !v }
        probe(it)
        return digitalCache[it.key] == false
    }

    suspend fun explicit(it: Item): Boolean {
        if (it.adult) return true
        if (it.isPerson) return false
        explicitCache[it.key]?.let { v -> return v }
        return probe(it)
    }

    /** One lookup answers both content checks: explicit (returned) and, for films, the home-release date. */
    private suspend fun probe(it: Item): Boolean {
        val d = runCatching {
            explicitGate.withPermit {
                if (it.type == "movie") get("/movie/${it.id}", mapOf("append_to_response" to "release_dates,keywords"), store = false)
                else get("/tv/${it.id}/keywords", store = false)
            }
        }.getOrNull() ?: return false
        var bad = d.optBoolean("adult", false)
        val kw = d.optJSONObject("keywords")?.optJSONArray("keywords") ?: d.optJSONArray("results")
        kw?.forEachObj { k -> if (k.optInt("id") in EXPLICIT_TAGS) bad = true }
        val today = java.time.LocalDate.now().toString()
        var home = false
        d.optJSONObject("release_dates")?.optJSONArray("results")?.forEachObj { c ->
            val country = c.optString("iso_3166_1")
            c.optJSONArray("release_dates")?.forEachObj { r ->
                if (r.optInt("type") in 4..6 && r.optString("release_date").take(10).let { it.isNotEmpty() && it <= today }) home = true
                val cert = r.optString("certification").trim().uppercase()
                when {
                    country == "US" && (cert == "NC-17" || cert == "X") -> bad = true
                    country == "GB" && cert == "R18" -> bad = true
                    country == "FR" && cert == "18" && r.optInt("type") == 3 -> bad = true
                }
            }
        }
        explicitCache[it.key] = bad
        if (it.type == "movie") digitalCache[it.key] = home
        CheckStore.put(it.key, bad, home || it.type != "movie")
        return bad
    }

    /** Not out yet: no date, or a date after today. */
    fun unreleased(it: Item): Boolean = !it.isPerson && (it.release.isEmpty() || it.release > java.time.LocalDate.now().toString())

    /** Applies Settings > Content to a list. keepUnreleased: Explore's Upcoming list. */
    /** deep: how many items get the full explicit check; the rest only TMDB's adult flag (long filmographies). */
    suspend fun screen(items: List<Item>, keepUnreleased: Boolean = false, deep: Int = 60, keepAnime: Boolean = false): List<Item> {
        var out = items
        if (Settings.hideUnreleased.value && !keepUnreleased) out = out.filter { !unreleased(it) }
        if (Settings.hideAnime.value && !keepAnime) out = out.filter { !anime(it) }
        val ex = Settings.hideExplicit.value
        val dg = Settings.hideNotDigital.value && !keepUnreleased
        if (ex || dg) out = coroutineScope {
            // checks run on in the background past the 1.2 s wait (their answers are kept for next time), so a slow
            // network never holds a page back
            val checks = out.mapIndexed { i, x ->
                val need = i < deep && !x.adult && ((ex && explicitCache[x.key] == null) || (dg && recentFilm(x) && digitalCache[x.key] == null))
                if (need) scope.async { probe(x) } else null
            }
            kotlinx.coroutines.withTimeoutOrNull(1200) { checks.filterNotNull().awaitAll() }
            out.filter { x -> !(ex && (x.adult || explicitCache[x.key] == true)) && !(dg && knownNotDigital(x)) }
        }
        return out
    }

    /** The instant part of [screen]: dates, TMDB's adult flag and titles already checked. No network. */
    fun quickScreen(items: List<Item>, keepUnreleased: Boolean = false): List<Item> {
        var out = items
        if (Settings.hideUnreleased.value && !keepUnreleased) out = out.filter { !unreleased(it) }
        if (Settings.hideAnime.value) out = out.filter { !anime(it) }
        if (Settings.hideExplicit.value) out = out.filter { !it.adult && explicitCache[it.key] != true }
        if (Settings.hideNotDigital.value && !keepUnreleased) out = out.filter { !knownNotDigital(it) }
        return out
    }

    /** More like this after the full check; runs after Details is on screen. */
    suspend fun refineSimilar(d: Details): Details {
        if (!Settings.hideExplicit.value && !Settings.hideNotDigital.value && !Settings.hideAnime.value) return d
        val ok = screen(d.similar).mapTo(HashSet()) { it.key }
        if (ok.size == d.similar.size) return d
        val out = d.copy(similar = d.similar.filter { it.key in ok })
        detailsCache["${d.item.type}:${d.item.id}"] = out
        return out
    }

    /** A cast page's titles after the full check (the most popular 80); runs after the page is on screen. */
    suspend fun refinePerson(p: Person): Person {
        if (!Settings.hideExplicit.value && !Settings.hideNotDigital.value) return p
        val ok = screen((p.credits + p.knownFor).distinctBy { it.key }.sortedByDescending { it.popularity }, deep = 80).mapTo(HashSet()) { it.key }
        return p.copy(credits = p.credits.filter { it.key in ok }, knownFor = p.knownFor.filter { it.key in ok })
    }

    /** Settings > Content changed: drop lists built with the old rules. */
    fun contentChanged() { homeCache = null; detailsCache.clear(); personCache.clear(); synchronized(cache) { cache.clear() } }

    // ---------- Search ----------
    suspend fun search(q: String): List<Item> = searchPage(q, 1).items

    /** Movies and series called something like [q], best first ([type] null: both). For [im.wills.mirror.ui.Voice]. */
    suspend fun titles(q: String, type: String?): List<Item> {
        val out = ArrayList<Item>()
        get("/search/${type ?: "multi"}", mapOf("query" to q)).optJSONArray("results")?.forEachObj { x ->
            val t = x.optStr("media_type") ?: type
            if (t == "movie" || t == "tv") out += normalize(x, t)
        }
        return quickScreen(out, keepUnreleased = true)
    }

    /** The movie or series with this IMDb id. */
    suspend fun byImdb(imdb: String): Item? {
        val d = get("/find/$imdb", mapOf("external_source" to "imdb_id"))
        return listOf("tv", "movie").firstNotNullOfOrNull { t -> d.optJSONArray("${t}_results")?.optJSONObject(0)?.let { normalize(it, t) } }
    }

    /** One page of search results (people with a photo, titles with a poster). */
    suspend fun searchPage(q: String, page: Int): RowPage {
        val g = genres()
        val d = get("/search/multi", mapOf("query" to q, "page" to page.toString()))
        val out = ArrayList<Item>()
        d.optJSONArray("results")?.forEachObj { x ->
            val mt = x.optStr("media_type")
            if (mt == "person") {
                val prof = x.optStr("profile_path")
                if (prof != null) {
                    var bd: String? = null
                    x.optJSONArray("known_for")?.forEachObj { k -> if (bd == null) bd = k.optStr("backdrop_path") }
                    out += Item(x.getInt("id"), "person", x.optString("name"), "", "", prof, bd, 0.0, emptyList(), emptyList(), isPerson = true)
                }
            } else if ((mt == "movie" || mt == "tv") && x.optStr("poster_path") != null) out += normalize(x, mt, g)
        }
        return RowPage(screen(out, keepAnime = true), page, d.optInt("total_pages", 1))
    }

    /** Trending this week, any page (page 1 is what [trendingAll] caches). */
    suspend fun trendingAllPage(page: Int): RowPage {
        if (page == 1) return RowPage(trendingAll(), 1, trendingTotal)
        val g = genres()
        val d = get("/trending/all/week", mapOf("page" to page.toString()))
        val out = ArrayList<Item>()
        d.optJSONArray("results")?.forEachObj { x -> if (usable(x, null)) out += normalize(x, x.optStr("media_type"), g) }
        return RowPage(screen(out), page, d.optInt("total_pages", 1))
    }
    @Volatile private var trendingTotal = Endless.MAX_PAGE

    /** Home's row past its first page: trending movies and series of that page, interleaved like [home]. */
    suspend fun homePage(page: Int): RowPage {
        if (page == 1) return RowPage(home(), 1, Endless.MAX_PAGE)
        val (a, b) = coroutineScope {
            listOf(async { trendingPage("/trending/movie/week", "movie", page) }, async { trendingPage("/trending/tv/week", "tv", page) }).awaitAll()
        }
        val out = ArrayList<Item>()
        for (i in 0 until maxOf(a.first.size, b.first.size)) for (it in listOf(a.first.getOrNull(i), b.first.getOrNull(i))) if (it != null) out += it
        return RowPage(screen(out), page, maxOf(a.second, b.second))
    }
    private suspend fun trendingPage(path: String, type: String, page: Int): Pair<List<Item>, Int> {
        val g = genres()
        val d = get(path, mapOf("page" to page.toString()))
        val out = ArrayList<Item>()
        d.optJSONArray("results")?.forEachObj { x -> if (usable(x, type)) out += normalize(x, type, g) }
        return out to d.optInt("total_pages", 1)
    }

    /**
     * More like this past the hand-picked first 16: TMDB's recommendations for the title, page by page (page 1 was
     * already used for the picks; duplicates are dropped by [Endless]). Artwork required, poorly rated titles left out.
     */
    suspend fun moreLikePage(type: String, id: Int, page: Int): RowPage {
        val g = genres()
        val d = get("/$type/$id/recommendations", mapOf("page" to page.toString()))
        val out = ArrayList<Item>()
        d.optJSONArray("results")?.forEachObj { x -> if (usable(x, type) && x.optDouble("vote_average", 0.0) >= 5) out += normalize(x, type, g) }
        return RowPage(screen(out), page, d.optInt("total_pages", 1))
    }

    @Volatile private var trendingAllCache: Pair<Long, List<Item>>? = null
    fun peekTrendingAll(): List<Item>? = trendingAllCache?.takeIf { System.currentTimeMillis() - it.first < 30 * 60_000L }?.second
    suspend fun trendingAll(): List<Item> {
        peekTrendingAll()?.let { return it }
        val g = genres()
        val d = get("/trending/all/week")
        trendingTotal = d.optInt("total_pages", Endless.MAX_PAGE)
        val out = ArrayList<Item>()
        d.optJSONArray("results")?.forEachObj { x -> if (usable(x, null)) out += normalize(x, x.optStr("media_type"), g) }
        return screen(out).also { trendingAllCache = System.currentTimeMillis() to it }
    }

    // ---------- People ----------
    private val personCache = lru<Int, Person>(24)

    fun peekPerson(id: Int): Person? = personCache[id]

    suspend fun person(id: Int): Person {
        personCache[id]?.let { return it }
        val built = buildPerson(id)
        personCache[id] = built
        return built
    }

    private suspend fun buildPerson(id: Int): Person {
        val g = genres()
        val p = get("/person/$id", mapOf("append_to_response" to "combined_credits"))
        val name = p.optString("name")
        val cc = p.optJSONObject("combined_credits")
        val credits = ArrayList<JSONObject>()
        cc?.optJSONArray("cast")?.forEachObj { credits += it }
        cc?.optJSONArray("crew")?.forEachObj { if (it.optString("job") in setOf("Director", "Creator", "Writer", "Screenplay")) credits += it }
        val seen = HashSet<String>()
        class C(val item: Item, val role: String, val talk: Boolean, val self: Boolean, val reality: Boolean)
        val all = ArrayList<C>()
        for (c in credits) {
            val t = c.optStr("media_type")
            if (t != "movie" && t != "tv") continue
            if (!seen.add(t + ":" + c.getInt("id"))) continue
            val n = normalize(c, t, g)
            val ch = c.optStr("character")?.trim()
            val role = if (ch != null && ch != "Self" && !Regex("^Self\\b").containsMatchIn(ch)) ch else if (ch != null) "Self" else c.optString("job")
            val ids = n.genreIds
            val talk = ids.any { it == 10767 || it == 10763 }
            val self = ch != null && (Regex("^(self|himself|herself|themselves)\\b", RegexOption.IGNORE_CASE).containsMatchIn(ch) || ch.lowercase() == name.lowercase())
            all += C(n, role, talk, self, 10764 in ids)
        }
        val okKeys = quickScreen(all.map { it.item }).mapTo(HashSet()) { it.key }
        all.retainAll { it.item.key in okKeys }
        val known = all.filter { !it.talk && it.role != "Self" }.sortedByDescending { it.item.popularity }.map { it.item }
        val withBd = known.filter { it.backdrop != null }
        return Person(
            id = p.getInt("id"), name = name, bio = p.optStr("biography") ?: "", born = p.optStr("birthday") ?: "", died = p.optStr("deathday") ?: "",
            place = p.optStr("place_of_birth") ?: "", department = p.optStr("known_for_department") ?: "", profile = p.optStr("profile_path"),
            backdrop = withBd.firstOrNull()?.backdrop, knownFor = (if (withBd.isNotEmpty()) withBd else known).take(6),
            credits = all.filter { !it.talk && !it.self && !it.reality }.map { it.item }.sortedByDescending { it.popularity },
        )
    }

    // ---------- ratings: IMDb from Cinemeta, TMDB's own score ----------
    /*
     * Will (2026-12-21): OMDb's free key allows 1,000 calls a day and info lines warm a whole page of titles at a time,
     * so it kept running out. Mirror now takes the IMDb rating from Cinemeta, Stremio's free metadata service (no key,
     * no daily limit; the same source Nuvio shows), one call per title, kept on the box for 3 days. OMDb is gone, and
     * with it Rotten Tomatoes, Metacritic and per-episode IMDb ratings (Cinemeta's episode scores aren't IMDb's).
     */
    private val imdbCache = ConcurrentHashMap<String, String>() // "" = Cinemeta has no rating for it
    private fun tmdbText(vote: Double) = if (vote > 0) String.format(java.util.Locale.US, "%.1f", vote) else null
    private fun imdbPeek(id: String) = imdbCache[id] ?: RatingStore.get(id)?.also { r -> imdbCache[id] = r }

    /** Ratings already on the box, or null when the IMDb one still has to be fetched. */
    fun peekRatings(imdbId: String?, vote: Double = 0.0): Ratings? {
        if (imdbId.isNullOrEmpty()) return Ratings(tmdb = tmdbText(vote))
        val r = imdbPeek(imdbId) ?: return null
        return Ratings(imdb = r.ifEmpty { null }, tmdb = tmdbText(vote))
    }

    /** Every rating for a title: IMDb from Cinemeta (one cached call), TMDB from [vote]. */
    suspend fun ratings(imdbId: String?, vote: Double = 0.0, type: String = "movie"): Ratings {
        peekRatings(imdbId, vote)?.let { return it }
        val r = cinemeta(type, imdbId!!) ?: return Ratings(tmdb = tmdbText(vote), ok = false) // unreachable: try again later
        return Ratings(imdb = r.ifEmpty { null }, tmdb = tmdbText(vote))
    }

    /** Cinemeta's IMDb rating: the rating, "" when it has none, null when it couldn't be reached. */
    private suspend fun cinemeta(type: String, id: String): String? = withContext(Dispatchers.IO) {
        try {
            val url = "https://v3-cinemeta.strem.io/meta/${if (type == "tv") "series" else "movie"}/$id.json"
            http.newCall(Request.Builder().url(url).build()).execute().use { res ->
                if (res.code == 404) return@use ""
                if (!res.isSuccessful) return@use null
                val r = JSONObject(res.body.string()).optJSONObject("meta")?.optStr("imdbRating")
                    ?.takeIf { it.toDoubleOrNull()?.let { v -> v > 0 } == true } ?: ""
                if (imdbCache.size > 2000) imdbCache.clear()
                imdbCache[id] = r; RatingStore.put(id, r)
                r
            }
        } catch (e: Exception) { null }
    }

    suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
}

// --- small JSON helpers ---
fun JSONObject.optStr(k: String): String? = if (isNull(k)) null else optString(k).ifEmpty { null }
inline fun JSONArray.forEachObj(f: (JSONObject) -> Unit) { for (i in 0 until length()) optJSONObject(i)?.let(f) }
inline fun JSONArray.findObj(f: (JSONObject) -> Boolean): JSONObject? { for (i in 0 until length()) { val o = optJSONObject(i) ?: continue; if (f(o)) return o }; return null }
fun JSONArray.ints(): List<Int> = (0 until length()).map { optInt(it) }



/** Cinemeta's IMDb ratings kept on the box for 3 days (they move slowly), up to 4,000 titles. "" = none. */
object RatingStore {
    private var prefs: android.content.SharedPreferences? = null
    private const val TTL = 3L * 24 * 3600_000L
    fun init(ctx: android.content.Context) { prefs = ctx.getSharedPreferences("ratings", android.content.Context.MODE_PRIVATE) }
    fun get(id: String): String? {
        val v = prefs?.getString(id, null) ?: return null
        val t = v.substringBefore('|').toLongOrNull() ?: return null
        return if (System.currentTimeMillis() - t > TTL) null else v.substringAfter('|')
    }
    fun put(id: String, r: String) {
        val pr = prefs ?: return
        if (pr.all.size > 4000) pr.edit().clear().apply()
        pr.edit().putString(id, "${System.currentTimeMillis()}|$r").apply()
    }
}

/**
 * The content checks' answers (Settings > Content), kept on the box: a new list needs around 40 of them, and asking again
 * every day is what made first visits slow. "Explicit" and "out on digital" don't change back, so they stay; "not out
 * yet" is only good for a day. One short line per title, appended as they come.
 */
object CheckStore {
    private const val MAX = 9000
    private var file: java.io.File? = null
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "checks").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private fun today() = System.currentTimeMillis() / 86_400_000L

    fun init(ctx: android.content.Context) {
        val f = java.io.File(ctx.filesDir, "checks.txt")
        file = f
        io.execute { runCatching {
            if (!f.exists()) return@execute
            val all = f.readLines()
            val lines = all.takeLast(MAX)
            for (l in lines) {
                val p = l.split(' ')
                if (p.size != 4) continue
                val home = p[2] == "1"
                Tmdb.knownCheck(p[0], p[1] == "1", if (home) true else if (p[3].toLongOrNull() == today()) false else null)
            }
            if (all.size > MAX * 3 / 2) f.writeText(lines.joinToString("\n", postfix = "\n"))
        } }
    }
    fun put(key: String, bad: Boolean, home: Boolean) {
        val f = file ?: return
        io.execute { runCatching { f.appendText("$key ${if (bad) 1 else 0} ${if (home) 1 else 0} ${today()}\n") } }
    }
}
