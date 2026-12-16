package im.wills.mirror.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
fun img(path: String?): String? = if (path.isNullOrEmpty()) null else IMG + "original" + path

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
) {
    val key get() = "$type:$id"
}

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
)

object Tmdb {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isV4 = TMDB_KEY.startsWith("eyJ")
    private val cache = ConcurrentHashMap<String, Deferred<JSONObject>>()

    suspend fun get(path: String, params: Map<String, String> = emptyMap()): JSONObject {
        val b = (API + path).toHttpUrl().newBuilder()
        if (!isV4) b.addQueryParameter("api_key", TMDB_KEY)
        b.addQueryParameter("language", "en-GB")
        b.addQueryParameter("include_adult", "false")
        for ((k, v) in params) b.setQueryParameter(k, v)
        val url = b.build()
        val key = url.toString()
        val d = cache.getOrPut(key) {
            scope.async {
                val req = Request.Builder().url(url).apply { if (isV4) header("Authorization", "Bearer $TMDB_KEY") }.build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw RuntimeException("TMDB ${r.code}")
                    JSONObject(r.body.string())
                }
            }
        }
        return try {
            d.await()
        } catch (e: Throwable) {
            cache.remove(key, d)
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
        )
    }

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
        homeCache = out
        return out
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
                for (c in listOf("GB", "US")) {
                    val r = res?.findObj { it.optString("iso_3166_1") == c } ?: continue
                    val rd = r.optJSONArray("release_dates")?.findObj { !it.optStr("certification").isNullOrEmpty() }
                    val cert = rd?.optStr("certification")
                    if (!cert.isNullOrEmpty()) return cert
                }
            } else {
                val res = d.optJSONObject("content_ratings")?.optJSONArray("results")
                for (c in listOf("GB", "US")) {
                    val r = res?.findObj { it.optString("iso_3166_1") == c }
                    val rating = r?.optStr("rating")
                    if (!rating.isNullOrEmpty()) return rating
                }
            }
        } catch (_: Exception) {
        }
        return ""
    }

    private val detailsCache = ConcurrentHashMap<String, Details>()
    fun peekDetails(type: String, id: Int) = detailsCache["$type:$id"]

    suspend fun details(type: String, id: Int): Details {
        detailsCache["$type:$id"]?.let { return it }
        val append = if (type == "movie") "credits,images,recommendations,similar,release_dates" else "credits,images,recommendations,similar,content_ratings"
        val d = get("/$type/$id", mapOf("append_to_response" to append, "include_image_language" to "en,null"))
        val base = normalize(d, type)
        val gs = ArrayList<String>(); val gids = ArrayList<Int>()
        d.optJSONArray("genres")?.forEachObj { gs += it.optString("name"); gids += it.getInt("id") }
        val out = Details(
            item = base.copy(genres = gs, genreIds = gids),
            tagline = d.optStr("tagline") ?: "",
            runtime = if (type == "movie") d.optInt("runtime", 0) else d.optJSONArray("episode_run_time")?.let { if (it.length() > 0) it.optInt(0) else 0 } ?: 0,
            cert = certification(d, type),
            logo = pickLogo(d.optJSONObject("images")?.optJSONArray("logos")),
            seasonCount = d.optInt("number_of_seasons", 0),
            lastYear = year(d.optStr("last_air_date")),
            status = d.optStr("status") ?: "",
            language = d.optJSONArray("spoken_languages")?.optJSONObject(0)?.optStr("english_name") ?: "",
        )
        detailsCache["$type:$id"] = out
        return out
    }

    suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
}

// --- small JSON helpers ---
fun JSONObject.optStr(k: String): String? = if (isNull(k)) null else optString(k).ifEmpty { null }
inline fun JSONArray.forEachObj(f: (JSONObject) -> Unit) { for (i in 0 until length()) optJSONObject(i)?.let(f) }
inline fun JSONArray.findObj(f: (JSONObject) -> Boolean): JSONObject? { for (i in 0 until length()) { val o = optJSONObject(i) ?: continue; if (f(o)) return o }; return null }
fun JSONArray.ints(): List<Int> = (0 until length()).map { optInt(it) }

