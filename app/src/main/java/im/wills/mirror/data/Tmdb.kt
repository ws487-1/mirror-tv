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
    val writers: List<String>,
    val similar: List<Item>,
    val seasons: List<Season>,
    val imdbId: String?,
)

/** Rating texts ("7.8", "93%", "74", "7.6"); null where a source has none. */
data class Ratings(val imdb: String? = null, val rt: String? = null, val mc: String? = null, val tmdb: String? = null)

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
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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
                http.newCall(req).execute().use { r ->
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
        val append = if (type == "movie") "credits,images,recommendations,similar,release_dates,external_ids" else "credits,images,recommendations,similar,content_ratings,external_ids"
        val d = get("/$type/$id", mapOf("append_to_response" to append, "include_image_language" to "en,null"))
        val base = normalize(d, type)
        val gs = ArrayList<String>(); val gids = ArrayList<Int>()
        d.optJSONArray("genres")?.forEachObj { gs += it.optString("name"); gids += it.getInt("id") }
        val credits = d.optJSONObject("credits")
        val crew = ArrayList<JSONObject>(); credits?.optJSONArray("crew")?.forEachObj { crew += it }
        val cast = ArrayList<CastMember>()
        // billed order; people with a photo first, topped up with the rest if there are fewer than 12
        val all = ArrayList<CastMember>()
        credits?.optJSONArray("cast")?.forEachObj { c -> all += CastMember(c.getInt("id"), c.optString("name").ifEmpty { c.optString("original_name") }, c.optString("character"), c.optStr("profile_path")) }
        cast += all.filter { it.photo != null }.take(12)
        if (cast.size < 12) cast += all.filter { it.photo == null && it.name.isNotEmpty() }.take(12 - cast.size)
        val directors = if (type == "movie") crew.filter { it.optString("job") == "Director" }.map { it.optString("name") }.distinct()
            else ArrayList<String>().also { l -> d.optJSONArray("created_by")?.forEachObj { l += it.optString("name") } }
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
            writers = writers,
            similar = pickMoreLike(d, type, genres()),
            seasons = if (seasons.isNotEmpty()) seasons else allSeasons,
            imdbId = d.optStr("imdb_id") ?: d.optJSONObject("external_ids")?.optStr("imdb_id"),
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


    // ---------- Explore (round 4): one list of sections for All / Movies / Series ----------
    /** isList: a list (Popular, Trending...), shown on the row above the genres. */
    class Section(val name: String, val movie: RowDef?, val tv: RowDef?, val isList: Boolean = false) {
        fun defs(tab: String) = when (tab) { "movie" -> listOfNotNull(movie); "tv" -> listOfNotNull(tv); else -> listOfNotNull(movie, tv) }
    }

    private val EXPLORE_GENRES = listOf(
        "Action" to (28 to 10759), "Adventure" to (12 to 10759), "Animation" to (16 to 16), "Comedy" to (35 to 35),
        "Crime" to (80 to 80), "Documentary" to (99 to 99), "Drama" to (18 to 18), "Family" to (10751 to 10751),
        "Fantasy" to (14 to 10765), "Horror" to (27 to null), "Mystery" to (9648 to 9648), "Romance" to (10749 to null),
        "Sci-Fi" to (878 to 10765), "Thriller" to (53 to null), "War" to (10752 to 10768), "Western" to (37 to 37),
    )

    /** A genre on Explore's genre row: its TMDB ids for films and series (null: TMDB has no series genre for it). */
    class Genre(val name: String, val movie: Int, val tv: Int?)
    val exploreGenres: List<Genre> = EXPLORE_GENRES.map { (n, ids) -> Genre(n, ids.first, ids.second) }
    fun genresFor(tab: String) = if (tab == "tv") exploreGenres.filter { it.tv != null } else exploreGenres

    /** The lists row (Popular, Trending...); every list combines with any genre. */
    val exploreLists: List<Section> by lazy {
        val us = mapOf("region" to "US")
        val today = java.time.LocalDate.now().toString()
        listOf(
            Section("Popular", RowDef("popular", "Popular", "/movie/popular", "movie", us), RowDef("popular", "Popular", "/tv/popular", "tv"), true),
            Section("Trending", RowDef("trending", "Trending", "/trending/movie/week", "movie"), RowDef("trending", "Trending", "/trending/tv/week", "tv"), true),
            Section("Now playing", RowDef("now", "Now playing", "/movie/now_playing", "movie", us), RowDef("onair", "On the air", "/tv/on_the_air", "tv"), true),
            Section("Top rated", RowDef("top", "Top rated", "/movie/top_rated", "movie", us), RowDef("top", "Top rated", "/tv/top_rated", "tv"), true),
            Section("Upcoming", RowDef("upcoming", "Upcoming", "/movie/upcoming", "movie", us), null, true),
            Section("New releases",
                RowDef("new", "New releases", "/discover/movie", "movie", mapOf("sort_by" to "primary_release_date.desc", "primary_release_date.lte" to today, "vote_count.gte" to "25", "region" to "US")),
                RowDef("new", "New releases", "/discover/tv", "tv", mapOf("sort_by" to "first_air_date.desc", "first_air_date.lte" to today, "vote_count.gte" to "15")), true),
            Section("Hidden gems",
                RowDef("gems", "Hidden gems", "/discover/movie", "movie", mapOf("sort_by" to "vote_average.desc", "vote_average.gte" to "7.4", "vote_count.gte" to "150", "vote_count.lte" to "1500")),
                RowDef("gems", "Hidden gems", "/discover/tv", "tv", mapOf("sort_by" to "vote_average.desc", "vote_average.gte" to "7.6", "vote_count.gte" to "80", "vote_count.lte" to "800")), true),
        )
    }

    /**
     * A list narrowed to a genre. TMDB's list endpoints (popular, trending, now playing...) can't filter by genre, so
     * those become /discover queries that match them: same sort, same date window, plus the genre.
     */
    private fun withGenre(d: RowDef, g: Genre): RowDef? {
        val gid = (if (d.type == "movie") g.movie else g.tv) ?: return null
        val now = java.time.LocalDate.now()
        val movie = d.type == "movie"
        val path = if (movie) "/discover/movie" else "/discover/tv"
        val p: Map<String, String> = when (d.id) {
            "popular" -> if (movie) mapOf("sort_by" to "popularity.desc", "vote_count.gte" to "50") else mapOf("sort_by" to "popularity.desc", "vote_count.gte" to "30")
            // trending this week: the most popular of recent releases (films out in the last 4 months, series with an episode this month)
            "trending" -> if (movie) mapOf("sort_by" to "popularity.desc", "primary_release_date.gte" to now.minusDays(120).toString(), "primary_release_date.lte" to now.toString())
                else mapOf("sort_by" to "popularity.desc", "air_date.gte" to now.minusDays(30).toString(), "air_date.lte" to now.toString())
            "now" -> mapOf("sort_by" to "popularity.desc", "with_release_type" to "2|3", "release_date.gte" to now.minusDays(42).toString(), "release_date.lte" to now.toString(), "region" to "US")
            "onair" -> mapOf("sort_by" to "popularity.desc", "air_date.gte" to now.toString(), "air_date.lte" to now.plusDays(7).toString())
            "top" -> if (movie) mapOf("sort_by" to "vote_average.desc", "vote_count.gte" to "300") else mapOf("sort_by" to "vote_average.desc", "vote_count.gte" to "200")
            "upcoming" -> mapOf("sort_by" to "popularity.desc", "with_release_type" to "2|3", "release_date.gte" to now.plusDays(1).toString(), "region" to "US")
            else -> d.params // already a /discover query
        }
        return RowDef(d.id, d.title, path, d.type, p + ("with_genres" to "$gid"))
    }

    fun exploreDefs(list: Section, genre: Genre?, tab: String): List<RowDef> =
        list.defs(tab).mapNotNull { if (genre == null) it else withGenre(it, genre) }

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
        val r = if (dt != null) ratings(dt.imdbId, it.rating) else null
        val runtime = dt?.runtime?.takeIf { r2 -> r2 > 0 }?.let { m -> if (m >= 60) ("${m / 60}h " + (if (m % 60 != 0) "${m % 60}m" else "")).trim() else "${m}m" }
        val inf = Info(listOfNotNull(it.year.ifEmpty { null }, runtime, dt?.cert?.ifEmpty { null }), r)
        if (dt != null) synchronized(infoCache) { infoCache[it.key] = inf }
        return inf
    }

    // ---------- Content filters (Settings > Content) ----------
    // Explicit = films known for real or near-pornographic sex, not ordinary R / 18 films. A title counts when:
    //  - TMDB marks it adult (pornography; TMDB already leaves these out of lists, this catches the rest), or
    //  - its US certification is NC-17 or X, or its UK one is R18, or its French theatrical one is 18, or
    //  - TMDB tags it "softcore" or "unsimulated sex".
    // Series only use the adult flag and the two tags (TV ratings don't separate sex from violence).
    private val explicitCache = lru<String, Boolean>(4000)
    private val explicitGate = kotlinx.coroutines.sync.Semaphore(8)
    private val EXPLICIT_TAGS = setOf(155477, 282903)

    // Not out on digital (Settings > Content): a film counts as out once any country has a digital, physical or
    // TV release dated today or earlier on TMDB. Only films from the last 9 months are checked: older ones are
    // taken as out (smaller films often have no home-release dates entered at all). Series are out once aired.
    private val digitalCache = lru<String, Boolean>(4000)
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

    // ---------- ratings (OMDb: IMDb, Rotten Tomatoes, Metacritic; TMDB's own score) ----------
    private val ratingCache = ConcurrentHashMap<String, Ratings>()
    private fun tmdbText(vote: Double) = if (vote > 0) String.format(java.util.Locale.US, "%.1f", vote) else null
    fun peekRatings(imdbId: String?, vote: Double = 0.0): Ratings? =
        (imdbId?.let { ratingCache[it] } ?: if (imdbId.isNullOrEmpty()) Ratings() else null)?.copy(tmdb = tmdbText(vote))

    /** Every rating for a title. One OMDb call (cached) covers IMDb, Rotten Tomatoes and Metacritic; TMDB comes from [vote]. */
    suspend fun ratings(imdbId: String?, vote: Double = 0.0): Ratings {
        peekRatings(imdbId, vote)?.let { return it }
        val r = withContext(Dispatchers.IO) {
            try {
                val url = "https://www.omdbapi.com/".toHttpUrl().newBuilder().addQueryParameter("i", imdbId).addQueryParameter("apikey", OMDB_KEY).build()
                http.newCall(Request.Builder().url(url).build()).execute().use { res ->
                    val o = JSONObject(res.body.string())
                    fun na(v: String?) = v?.takeIf { it.isNotBlank() && it != "N/A" }
                    var rt: String? = null; var mc: String? = null
                    o.optJSONArray("Ratings")?.forEachObj { x ->
                        when (x.optString("Source")) {
                            "Rotten Tomatoes" -> rt = na(x.optString("Value"))
                            "Metacritic" -> mc = na(x.optString("Value"))?.substringBefore("/")
                        }
                    }
                    if (mc == null) mc = na(o.optStr("Metascore"))
                    Ratings(imdb = na(o.optStr("imdbRating")), rt = rt, mc = mc).also { if (ratingCache.size > 400) ratingCache.clear(); ratingCache[imdbId!!] = it }
                }
            } catch (e: Exception) { Ratings() }
        }
        return r.copy(tmdb = tmdbText(vote))
    }

    private val imdbSeasons = java.util.concurrent.ConcurrentHashMap<String, Map<Int, String>>()

    /** IMDb ratings for every episode of a season (one OMDb call): episode number to rating. */
    suspend fun imdbSeason(imdbId: String?, season: Int): Map<Int, String> {
        if (imdbId.isNullOrEmpty() || OMDB_KEY.isEmpty()) return emptyMap()
        val key = "$imdbId:$season"
        imdbSeasons[key]?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val url = "https://www.omdbapi.com/".toHttpUrl().newBuilder().addQueryParameter("i", imdbId)
                    .addQueryParameter("Season", season.toString()).addQueryParameter("apikey", OMDB_KEY).build()
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    val out = HashMap<Int, String>()
                    JSONObject(r.body.string()).optJSONArray("Episodes")?.forEachObj { e ->
                        val n = e.optString("Episode").toIntOrNull() ?: return@forEachObj
                        e.optStr("imdbRating")?.takeIf { it != "N/A" }?.let { out[n] = it }
                    }
                    if (imdbSeasons.size > 40) imdbSeasons.clear()
                    imdbSeasons[key] = out
                    out
                }
            } catch (e: Exception) { emptyMap() }
        }
    }

    suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
}

// --- small JSON helpers ---
fun JSONObject.optStr(k: String): String? = if (isNull(k)) null else optString(k).ifEmpty { null }
inline fun JSONArray.forEachObj(f: (JSONObject) -> Unit) { for (i in 0 until length()) optJSONObject(i)?.let(f) }
inline fun JSONArray.findObj(f: (JSONObject) -> Boolean): JSONObject? { for (i in 0 until length()) { val o = optJSONObject(i) ?: continue; if (f(o)) return o }; return null }
fun JSONArray.ints(): List<Int> = (0 until length()).map { optInt(it) }

