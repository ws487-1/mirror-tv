package im.wills.mirror.data

import android.media.MediaCodecList
import android.media.MediaFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Trailers (round 9). TMDB names each title's trailer by its YouTube id; Mirror asks YouTube's player API for the
 * stream files the way the apps on Apple Vision Pro do (the same route Nuvio takes), and plays the separate video
 * and audio files in Media3 itself, so there is no YouTube player, logo or overlay. The tallest video the box can
 * decode (up to 4K, or 1080p by setting) without HDR is picked; when there are no separate files, the HLS or
 * combined file is used instead.
 *
 * Written for Mirror; it shares no code with Nuvio.
 */
object Trailers {
    /** What to play: a video file and an audio file to merge, or one stream (HLS or combined) with [audio] null. */
    class Source(val video: String, val audio: String?, val hls: Boolean, val height: Int, val userAgent: String, val label: String = "")

    /** Settings > About > Trailer test, and what went wrong lately: a short log of each step. */
    val log = java.util.Collections.synchronizedList(ArrayList<String>())
    fun note(s: String) { log += s; while (log.size > 60) log.removeAt(0) }

    private const val WEB_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    // the public key the YouTube website itself sends; used when the watch page can't be read
    private const val PUBLIC_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"

    private class Client(val name: String, val id: String, val version: String, val ua: String, val extra: Map<String, Any>)
    private val CLIENTS = listOf(
        // The Vision Pro client: up to 4K, and its files download without YouTube's proof-of-origin token. The iPhone
        // client (first until v38) now gets 403 on every file without one (Will's trailer test, 2026-12-21).
        Client("VISIONOS", "101", "1.02", WEB_UA, mapOf("deviceMake" to "Apple", "deviceModel" to "RealityDevice17,1", "osName" to "visionOS", "osVersion" to "26.5.23O471")),
        // YouTube Studio's iPhone client: 1080p H.264 at most, no token either, and the only one of the two that is
        // given videos marked "made for kids" (family film and cartoon trailers), which Vision Pro is refused.
        Client("IOS_PRODUCER", "92", "0.147.945", "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            mapOf("deviceMake" to "Apple", "deviceModel" to "iPhone16,2", "osName" to "iPhone", "osVersion" to "18.3.2.22D82")),
    )

    /** Title -> its YouTube ids, best first (empty = TMDB lists none). The next is tried when one won't play. */
    private val keys = ConcurrentHashMap<String, List<String>>()
    private const val KEYS_MAX = 4
    private val sources = object : LinkedHashMap<String, Pair<Long, List<Source>>>(16, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<Long, List<Source>>>) = size > 40
    }
    private val lock = Mutex()
    private var apiKey: String? = null
    private var visitor: String? = null
    private var configAt = 0L

    /** Drops a title's fetched stream links (Details closed): they're only good for a few hours anyway. */
    fun forget(type: String, id: Int) {
        val ks = keys["$type:$id"] ?: return
        synchronized(sources) { sources.keys.removeAll { s -> ks.any { s.startsWith("$it:") } } }
    }

    /** TMDB's trailers for a title, best first: official YouTube trailers, then others, then teasers. */
    suspend fun youtubeKeys(type: String, id: Int): List<String>? {
        val k = "$type:$id"
        keys[k]?.let { return it }
        val list = runCatching { Tmdb.get("/$type/$id/videos", mapOf("language" to "en-US")) }.getOrNull()?.optJSONArray("results") ?: return null
        return rank(list).also { keys[k] = it }
    }

    private fun rank(list: JSONArray): List<String> {
        val vids = ArrayList<JSONObject>()
        list.forEachObj { if (it.optString("site") == "YouTube" && it.optString("key").isNotEmpty() && it.optString("type") in setOf("Trailer", "Teaser")) vids += it }
        return vids.sortedWith(compareBy(
            { if (it.optString("type") == "Trailer") 0 else 1 },
            { if (it.optBoolean("official")) 0 else 1 },
            { -(it.optInt("size")) },
        )).map { it.optString("key") }.distinct().take(KEYS_MAX)
    }

    /** The trailer for a title, ready to play (null when there isn't one or it can't be fetched). */
    suspend fun source(type: String, id: Int, maxHeight: Int): Source? = candidates(type, id, maxHeight).firstOrNull()

    /**
     * Every way found to play a title's trailer, best first: each YouTube client's separate video + audio files, then
     * its HLS stream, then a combined file. The player falls back down this list when one fails. Found lists are kept
     * for 3 hours; a failed lookup only for 5 minutes, so a passing network hiccup doesn't switch trailers off.
     */
    /** True only when TMDB answered and lists no YouTube trailer for the title (not when a lookup merely failed). */
    fun knownNone(type: String, id: Int) = keys["$type:$id"]?.isEmpty() == true

    /** The title's details brought TMDB's video list along: kept so no separate lookup is needed. */
    fun noteVideos(type: String, id: Int, list: JSONArray?) { if (!keys.containsKey("$type:$id")) keys["$type:$id"] = list?.let { rank(it) } ?: emptyList() }

    /**
     * Whether the Trailer button shows (round 16): TMDB lists a YouTube trailer, and its streams weren't already
     * found unplayable. Asks the network only when the key isn't known yet (details normally bring it).
     */
    suspend fun playable(type: String, id: Int): Boolean {
        val ks = youtubeKeys(type, id).orEmpty()
        // each upload: not looked up yet, or looked up and playable
        return ks.any { key ->
            val found = synchronized(sources) { sources.entries.filter { it.key.startsWith("$key:") }.map { it.value.second } }
            found.isEmpty() || found.any { it.isNotEmpty() }
        }
    }

    suspend fun candidates(type: String, id: Int, maxHeight: Int, refresh: Boolean = false): List<Source> {
        val ks = youtubeKeys(type, id)
        if (ks == null) { note("$type:$id: couldn't ask TMDB for its trailers"); return emptyList() }
        if (ks.isEmpty()) { note("$type:$id: TMDB lists no YouTube trailer"); return emptyList() }
        // the best upload may be blocked in this country, taken down or age-limited: go on to the title's next one
        for (key in ks) lookup(key, maxHeight, refresh).let { if (it.isNotEmpty()) return it }
        return emptyList()
    }

    private suspend fun lookup(key: String, maxHeight: Int, refresh: Boolean): List<Source> {
        val ck = "$key:$maxHeight"
        synchronized(sources) { sources[ck] }?.let { (at, s) ->
            val ttl = if (s.isEmpty()) (if (refresh) 0L else 5 * 60_000L) else 3 * 3600_000L
            if (System.currentTimeMillis() - at < ttl) return s
        }
        val s = withContext(Dispatchers.IO) { runCatching { resolve(key, maxHeight) }.getOrElse { note("lookup failed: ${it.message}"); emptyList() } }
        synchronized(sources) { sources[ck] = System.currentTimeMillis() to s }
        return s
    }

    private suspend fun config(fresh: Boolean = false) = lock.withLock {
        // [fresh]: a new visitor id, unless another lookup fetched one moments ago
        if (fresh && System.currentTimeMillis() - configAt > 10_000L) configAt = 0L
        if (apiKey != null && System.currentTimeMillis() - configAt < 3600_000L) return@withLock
        val html = runCatching {
            Tmdb.http.newCall(Request.Builder().url("https://www.youtube.com/?hl=en").header("User-Agent", WEB_UA)
                .header("Accept-Language", "en-US,en;q=0.9").build()).execute().use { it.body.string() }
        }.getOrNull() ?: ""
        apiKey = Regex("\"INNERTUBE_API_KEY\":\"([^\"]+)\"").find(html)?.groupValues?.get(1) ?: PUBLIC_KEY
        visitor = Regex("\"VISITOR_DATA\":\"([^\"]+)\"").find(html)?.groupValues?.get(1)
        configAt = System.currentTimeMillis()
    }

    private suspend fun resolve(videoId: String, maxHeight: Int): List<Source> {
        config()
        val first = CLIENTS.map { it to ask(videoId, it) }
        // "Sign in to confirm you're not a bot" is handed out at random per visitor: ask again as a new one
        val answers = if (first.any { it.second?.optJSONObject("streamingData") != null } || first.none { bot(it.second) }) first
            else { note("$videoId: bot check, asking again"); config(fresh = true); CLIENTS.map { it to ask(videoId, it) } }
        val adaptive = ArrayList<Source>(); val hls = ArrayList<Source>(); val muxed = ArrayList<Source>()
        // with 4K chosen, the same files at 1080p come next, so a 4K stream that fails falls back to 1080p
        val lower = ArrayList<Source>()
        for ((c, res) in answers) {
            if (res == null) continue
            val ps = res.optJSONObject("playabilityStatus")
            val sd = res.optJSONObject("streamingData")
            if (sd == null) { note("$videoId ${c.name}: ${ps?.optString("status")} ${ps?.optString("reason") ?: ""}".trim()); continue }
            val best = pickAdaptive(sd, maxHeight, c)?.also { adaptive += it }
            if (maxHeight > 1080 && (best == null || best.height > 1080)) pickAdaptive(sd, 1080, c)?.let { lower += it }
            sd.optStr("hlsManifestUrl")?.let { hls += Source(it, null, true, 0, c.ua, "${c.name} HLS") }
            parse(sd.optJSONArray("formats")).maxByOrNull { it.height }?.let { muxed += Source(it.url, null, false, it.height, c.ua, "${c.name} combined ${it.height}p") }
        }
        // tallest first across the clients; the same height keeps the clients' order
        val all = (adaptive + lower).distinctBy { it.video }.sortedByDescending { it.height } + hls + muxed
        note("$videoId: ${all.size} ways to play" + (all.firstOrNull()?.let { " (best: ${it.label})" } ?: ""))
        return all
    }

    private fun ask(videoId: String, c: Client): JSONObject? = runCatching { player(videoId, c) }.getOrElse { note("$videoId ${c.name}: ${it.message}"); null }
    private fun bot(r: JSONObject?) = r?.optJSONObject("playabilityStatus")?.let { it.optString("status") == "LOGIN_REQUIRED" && "bot" in it.optString("reason") } == true

    private fun player(videoId: String, c: Client): JSONObject {
        val ctx = JSONObject().put("clientName", c.name).put("clientVersion", c.version).put("hl", "en")
        c.extra.forEach { (k, v) -> ctx.put(k, v) }
        val body = JSONObject()
            .put("videoId", videoId).put("contentCheckOk", true).put("racyCheckOk", true)
            .put("context", JSONObject().put("client", ctx))
            .put("playbackContext", JSONObject().put("contentPlaybackContext", JSONObject().put("html5Preference", "HTML5_PREF_WANTS")))
        val req = Request.Builder().url("https://www.youtube.com/youtubei/v1/player?key=$apiKey&prettyPrint=false")
            .header("User-Agent", c.ua).header("Origin", "https://www.youtube.com")
            .header("X-YouTube-Client-Name", c.id).header("X-YouTube-Client-Version", c.version)
            .apply { visitor?.let { header("X-Goog-Visitor-Id", it) } }
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        Tmdb.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw RuntimeException("player ${r.code}")
            return JSONObject(r.body.string())
        }
    }

    private class Fmt(val url: String, val mime: String, val codec: String, val height: Int, val width: Int, val bitrate: Int, val hdr: Boolean, val audio: Boolean, val fps: Int)

    private fun parse(a: JSONArray?): List<Fmt> {
        val out = ArrayList<Fmt>()
        a?.forEachObj { f ->
            val url = f.optStr("url") ?: return@forEachObj // ciphered files need the web player's code: skipped
            val mt = f.optString("mimeType") // video/mp4; codecs="avc1.640028"
            val mime = mt.substringBefore(";").trim()
            val codec = Regex("codecs=\"([^\"]+)\"").find(mt)?.groupValues?.get(1) ?: ""
            val tc = f.optJSONObject("colorInfo")?.optString("transferCharacteristics") ?: ""
            val hdr = "HDR" in f.optString("qualityLabel") || tc.contains("SMPTEST2084") || tc.contains("ARIB")
            out += Fmt(url, mime, codec, f.optInt("height"), f.optInt("width"), f.optInt("bitrate"), hdr, mime.startsWith("audio/"), f.optInt("fps", 30))
        }
        return out
    }

    private fun pickAdaptive(sd: JSONObject, maxHeight: Int, c: Client): Source? {
        val adaptive = parse(sd.optJSONArray("adaptiveFormats"))
        val videos = adaptive.filter { !it.audio && !it.hdr && it.height in 1..maxHeight && decodable(it) }
        // tallest first; at the same height H.264, then VP9, then AV1 (lighter for TV boxes), then bitrate
        val v = videos.sortedWith(compareBy({ -it.height }, { codecRank(it.codec) }, { -it.bitrate })).firstOrNull() ?: return null
        val audios = adaptive.filter { it.audio }
        val a = audios.filter { it.mime == "audio/mp4" }.maxByOrNull { it.bitrate } ?: audios.maxByOrNull { it.bitrate } ?: return null
        return Source(v.url, a.url, false, v.height, c.ua, "${c.name} ${v.height}p ${v.codec.substringBefore('.')}")
    }

    private fun codecRank(c: String) = when {
        c.startsWith("avc1") -> 0
        c.startsWith("vp9") || c.startsWith("vp09") -> 1
        c.startsWith("av01") -> 2
        else -> 3
    }

    private val decoders by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS) }

    /** The box has a decoder for this codec at this size (so 4K VP9 is only picked where it can play). */
    private fun decodable(f: Fmt): Boolean {
        val mime = when {
            f.codec.startsWith("avc1") -> MediaFormat.MIMETYPE_VIDEO_AVC
            f.codec.startsWith("vp9") || f.codec.startsWith("vp09") -> MediaFormat.MIMETYPE_VIDEO_VP9
            f.codec.startsWith("av01") -> MediaFormat.MIMETYPE_VIDEO_AV1
            else -> return false
        }
        val fmt = MediaFormat.createVideoFormat(mime, maxOf(1, f.width), maxOf(1, f.height))
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, f.fps)
        return runCatching { decoders.findDecoderForFormat(fmt) != null }.getOrDefault(false)
    }
}
