package im.wills.mirror

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry
import im.wills.mirror.data.Addon
import im.wills.mirror.data.Addons
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Settings
import im.wills.mirror.ui.GreetPhase
import im.wills.mirror.ui.Greeting
import im.wills.mirror.ui.PlayerHooks
import im.wills.mirror.ui.Screen
import im.wills.mirror.ui.Voice
import org.json.JSONObject
import org.junit.Test
import java.net.InetSocketAddress

/** Voice control (ui/Voice.kt): links play a title's first source, another source can be asked for, and the answer says how it went. */
class VoiceTest : ShotBase() {
    private fun pic(name: String) { if (System.getenv("MIRROR_SHOTS") != null) shot(name) }
    private val engines = ArrayList<Pair<String?, FakeEngine>>()

    private fun link(s: String) = ui {
        InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, Intent(Intent.ACTION_VIEW, Uri.parse(s)))
    }
    private fun dump(vararg args: String): String {
        val w = java.io.StringWriter()
        ui { rule.activity.dump("", null, java.io.PrintWriter(w, true), arrayOf(*args)) }
        return w.toString()
    }
    private fun status() = JSONObject(dump("status").lines().single { it.startsWith("MIRROR ") }.removePrefix("MIRROR "))
    private fun request() = status().getJSONObject("request")
    private fun player() = status().optJSONObject("player")
    private fun until(what: String, ms: Long = 30_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { check(System.currentTimeMillis() < end) { "never: $what. ${status()}" }; pause(100) }
    }
    private fun fails(url: String, part: String) {
        link(url); until("$url fails") { request().getString("state") != "working" }
        check(request().getString("state") == "failed" && part in request().getString("note")) { "$url: ${request()}" }
    }
    /** The newest player starts showing a picture. */
    private fun picture() { ui { engines.last().second.onFirstFrame() }; pause(500) }

    @Test fun voice() {
        rule.mainClock.autoAdvance = false
        val server = com.sun.net.httpserver.HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            val body = """{"streams":[${listOf("a", "b", "c").joinToString(",") { """{"name":"Fake 1080p","title":"Source $it 2 GB","url":"https://example.invalid/$it.mkv?key=secret"}""" }}]}""".toByteArray()
            x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) }
        }
        server.start()
        PlayerHooks.engine = { _, s -> FakeEngine().also { engines += s?.url?.substringAfterLast('/')?.take(1) to it } }
        ui { Addons.list.clear() }

        // during the greeting, and without addons
        fails("mirror://play?title=Severance", "no addons")
        check(Greeting.phase.value == GreetPhase.Done)
        ui { Addons.list += Addon("http://127.0.0.1:${server.address.port}/manifest.json", "Fake", emptyList(), true, null); Settings.skipSegments.value = "off" }
        check(!Settings.autoSource.value) { "the list normally shows: voice plays anyway" }
        fails("mirror://source", "Nothing is playing")
        fails("mirror://dance", "doesn't know")
        fails("mirror://play", "doesn't say")
        fails("mirror://play?title=qqzzxxqqzzxx", "couldn't find that title")

        ui { Library.clearWatched() } // the sample history
        // from deep in the app, by name, never watched: the first episode, its first source
        go(Screen.Settings, 1000)
        link("mirror://play?id=n1&title=severance&type=tv")
        until("Severance opens") { player() != null }
        check(request().getString("state") == "working" && request().getString("id") == "n1" && player()!!.getString("state") == "loading") { status() }
        picture()
        player()!!.let { check(it.getString("title") == "Severance" && it.getInt("season") == 1 && it.getInt("episode") == 1 && it.getString("state") == "playing") { it } }
        check(request().getString("state") == "done" && engines.single().first == "a" && status().getString("screen") == "player")
        check("secret" !in dump() && "example.invalid" !in dump("status")) { "stream addresses stay private" }
        pause(500); check(nav.stack.map { it.screen::class } == listOf(Screen.Home::class, Screen.Player::class)) { nav.stack.map { it.screen } }

        // pause and play keys
        ui { engines.last().second.seekTo(600_000) }
        key(KeyEvent.KEYCODE_MEDIA_PAUSE); check(!engines.last().second.playing && player()!!.getString("state") == "paused"); pic("voice-1-paused")
        key(KeyEvent.KEYCODE_MEDIA_PAUSE); check(!engines.last().second.playing) { "pause twice stays paused" }
        key(KeyEvent.KEYCODE_MEDIA_PLAY); check(engines.last().second.playing)
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); check(!engines.last().second.playing)
        // asked for again: it plays on
        link("mirror://play?imdb=tt11280740&season=1&episode=1"); until("plays on") { request().getString("state") == "done" }
        check(engines.size == 1 && engines[0].second.playing)

        // a title that can't be found or hasn't aired leaves it playing
        fails("mirror://play?title=qqzzxxqqzzxx", "couldn't find"); fails("mirror://play?title=Severance&season=1&episode=99", "couldn't find that episode")
        check(engines.size == 1 && !engines[0].second.released)

        // Back closes the panel while it's looking
        link("mirror://source"); pause(200); back(); until("called off") { request().getString("state") == "failed" }
        check("closed" in request().getString("note"))

        link("mirror://source"); pause(200); ui { nav.pop() }; until("player gone") { player() == null }
        check(request().getString("state") == "failed") { status() }
        link("mirror://play?title=Severance"); until("back on") { engines.size == 2 }; ui { engines[1].second.seekTo(600_000) }; picture(); engines.removeAt(0)

        // this source isn't working: b, then c, then nothing left; the place is kept
        val at = engines.last().second.at
        for ((n, want) in listOf("b", "c").withIndex()) {
            link("mirror://source?id=s$n")
            pause(900); pic("voice-2-streams-$want")
            until("source $want") { engines.last().first == want }
            check(engines[n].second.released && request().getString("state") == "working") { status() }
            until("resumes at the same place") { engines.last().second.at >= at }
            picture(); check(request().getString("state") == "done" && "Source $want" in player()!!.getString("source")) { status() }
        }
        fails("mirror://source", "no other source"); pause(500); pic("voice-3-none-left")
        check(engines.size == 3 && !engines.last().second.released) { "the last one stays" }
        // a source that fails says so, and the next request moves on (the round started over)
        link("mirror://source"); until("a again") { engines.last().first == "a" }
        ui { engines.last().second.onError("This source couldn't be played", false) }; pause(300)
        check(request().getString("state") == "failed" && player()!!.getString("state") == "error") { status() }
        link("mirror://source"); until("b again") { engines.last().first == "b" }; picture()
        check(request().getString("state") == "done")

        // progress: the next one after a finished episode, the one in progress, and up to date
        val show = "tt11280740"
        fun last(s: Int, e: Int, done: Boolean) = ui { Library.saveLastEpisode(show, Library.LastEp(s, e, "", null, 50, done)) }
        val before = engines.size
        ui { nav.home() }; pause(1500); check(player() == null && status().getString("screen") == "home")
        last(1, 9, true); link("mirror://play?title=Severance"); until("season 2") { player()?.getInt("season") == 2 && player()?.getInt("episode") == 1 }
        check(engines.size == before + 1); picture()
        // from one title straight to another: the first player is gone before the second starts
        link("mirror://play?title=Dune&year=1984&type=movie"); until("Dune") { player()?.optString("title") == "Dune" }
        check(engines[engines.size - 2].second.released && player()!!.getString("imdb") == "tt0087182") { status() }; picture()
        last(2, 4, false); link("mirror://play?tmdb=95396&type=tv"); until("2x4") { player()?.optInt("episode") == 4 }; picture()
        val d = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", 95396) }
        link("mirror://play?title=Severance&episode=latest"); until("the latest") { player()?.optInt("episode") == d.lastAired!!.second && player()?.optInt("season") == d.lastAired!!.first }; picture()
        // a finished series
        ui { Library.saveLastEpisode("tt0903747", Library.LastEp(5, 16, "", null, 50, true)) }
        fails("mirror://play?title=Breaking%20Bad", "seen every episode")
        server.stop(0)
    }

    @Test fun titles() {
        fun item(id: Int, t: String, y: String) = Item(id, "tv", t, y, "", null, null, 0.0, emptyList(), emptyList())
        val l = listOf(item(1, "Bones and All", "2022"), item(2, "Bones", "2005"), item(3, "Bones", "1990"))
        check(Voice.best(l, "bones", null, emptySet())!!.id == 2)
        check(Voice.best(l, "bones", "1990", emptySet())!!.id == 3)
        check(Voice.best(l, "bones", null, setOf("tv:3"))!!.id == 3)
        check(Voice.best(l, "the bone show", null, emptySet())!!.id == 1)
        check(Voice.plain("Grey’s Anatomy") == "greys anatomy" && Voice.plain("The Pokémon & Co") == "pokemon and co")
        check(Voice.best(emptyList(), "x", null, emptySet()) == null)
    }
}
