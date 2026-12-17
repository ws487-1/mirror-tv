package im.wills.mirror.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

/**
 * IntroDB (introdb.app): community timings of intros, recaps, end credits ("outro") and post-credits scenes, by
 * IMDb id (and season / episode). Mirror uses them for the Skip intro / Skip recap button and to know where a
 * title's credits start, which decides when it counts as watched (see [WatchRules]).
 */
object IntroDb {
    /** One stretch of a video, in seconds. */
    class Segment(val start: Double, val end: Double, val confidence: Double, val submissions: Int)
    class Segments(val intro: Segment?, val recap: Segment?, val outro: Segment?, val postCredits: Segment?)

    private val cache = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Segments?>(16, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Segments?>) = size > 60
    })

    /** Segments for a movie ([season] 0) or an episode; null when IntroDB can't be reached or has nothing. */
    suspend fun segments(imdb: String?, season: Int, episode: Int): Segments? {
        if (imdb == null || !imdb.matches(Regex("tt\\d{7,8}"))) return null
        val k = "$imdb:$season:$episode"
        if (cache.containsKey(k)) return cache[k]
        val url = "https://api.introdb.app/segments?imdb_id=$imdb" + if (season > 0) "&season=$season&episode=$episode" else "&is_movie=true"
        val r = withContext(Dispatchers.IO) {
            runCatching {
                Tmdb.http.newCall(Request.Builder().url(url).header("X-API-Key", INTRODB_KEY).build()).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    val o = JSONObject(res.body.string())
                    fun seg(n: String) = o.optJSONObject(n)?.let { s ->
                        val a = s.optDouble("start_sec", Double.NaN); val b = s.optDouble("end_sec", Double.NaN)
                        if (a.isNaN() || b.isNaN() || b <= a) null else Segment(a, b, s.optDouble("confidence", 0.0), s.optInt("submission_count"))
                    }
                    Segments(seg("intro"), seg("recap"), seg("outro"), seg("post_credits"))
                }
            }.getOrNull()
        }
        cache[k] = r
        return r
    }
}

/**
 * When a movie or episode counts as started and as finished. Mirror's own rules, set after looking at how Stremio
 * (and so WuPlay, a Stremio fork) and Nuvio decide (2026-12-17):
 *  - Started: once at least 2 minutes have really been played (1 minute for videos under 30 minutes). Seeking
 *    doesn't count, so opening something and leaving within seconds leaves no trace.
 *  - Finished: when the credits begin, if IntroDB knows where they begin; otherwise at 90% of a movie, and for an
 *    episode at 2 minutes before the end or 95%, whichever comes first (never before 85%). Reaching the very end
 *    always counts.
 */
object WatchRules {
    fun started(playedSec: Int, durSec: Int): Boolean = playedSec >= (if (durSec in 1..1800) 60 else 120)

    /** Where "finished" begins, in seconds. */
    fun finishAt(durSec: Int, episode: Boolean, creditsStart: Double?): Int {
        if (durSec <= 0) return Int.MAX_VALUE
        // trust IntroDB's credits only when they sit in the last third and inside this file's length
        if (creditsStart != null && creditsStart > durSec * .66 && creditsStart < durSec - 5) return creditsStart.toInt()
        return if (!episode) (durSec * .90).toInt()
        else maxOf((durSec * .85).toInt(), minOf((durSec * .95).toInt(), durSec - 120))
    }
}
