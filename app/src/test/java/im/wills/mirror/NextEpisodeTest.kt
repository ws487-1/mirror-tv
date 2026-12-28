package im.wills.mirror

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import im.wills.mirror.data.Addon
import im.wills.mirror.data.Addons
import im.wills.mirror.ui.GreetPhase
import im.wills.mirror.ui.Greeting
import im.wills.mirror.ui.LoadLine
import im.wills.mirror.ui.Playhead
import im.wills.mirror.ui.Screen
import org.junit.Test
import java.net.InetSocketAddress

/**
 * v45: from one episode to the next Home never shows, the controls only show when asked for, and the bars move on every frame.
 * A small addon on this machine answers with streams; the player is a stand-in. Pictures go to build/tour with MIRROR_SHOTS=1.
 */
class NextEpisodeTest : ShotBase() {
    private val pics = System.getenv("MIRROR_SHOTS") != null
    private fun pic(name: String) { if (pics) shot(name) }

    /** The greeting with its line drawn in (tests have no surface), then one episode into the next. */
    @Test fun greetingThenNextEpisode() {
        rule.mainClock.autoAdvance = false
        var line: LoadLine? = null; var n = 0; var lastX = -1f
        val t0 = System.currentTimeMillis()
        while (Greeting.phase.value != GreetPhase.Done && System.currentTimeMillis() - t0 < 60_000) {
            pause(30)
            val v = find(rule.activity.window.decorView)
            if (v != null) {
                line = v.tag as LoadLine
                val t = android.os.SystemClock.uptimeMillis()
                line.move(t)
                val x = LoadLine::class.java.getDeclaredField("x").apply { isAccessible = true }.getFloat(line)
                check(x >= lastX) { "the line went back: $lastX to $x" }; lastX = x
                if (pics && n++ % 12 == 0) {
                    val b = rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
                    val own = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    line.draw(android.graphics.Canvas(own), v.width.toFloat(), v.height.toFloat(), 1f, t)
                    val at = IntArray(2); v.getLocationInWindow(at)
                    android.graphics.Canvas(b).drawBitmap(own, at[0].toFloat(), at[1].toFloat(), null)
                    java.io.File("build/tour").apply { mkdirs() }.resolve("greet-%02d.png".format(n / 12)).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    println("LINE ${n / 12} x=$x at ${System.currentTimeMillis() - t0} ms")
                }
            }
        }
        check(line != null && lastX > .99f) { "the line should be full when the words leave: $lastX" }

        val server = com.sun.net.httpserver.HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            val body = """{"streams":[{"name":"Fake","title":"One 2 GB","url":"https://example.invalid/a.mkv"},{"name":"Fake","title":"Two 1 GB","url":"https://example.invalid/b.mkv"}]}""".toByteArray()
            x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) }
        }
        server.start()
        ui { Addons.list.clear(); Addons.list += Addon("http://127.0.0.1:${server.address.port}/manifest.json", "Fake", listOf("series"), true, null); im.wills.mirror.data.Settings.skipSegments.value = "off" }
        val engines = ArrayList<FakeEngine>()
        im.wills.mirror.ui.PlayerHooks.engine = { _, _ -> FakeEngine().also { engines += it } }
        val tm = im.wills.mirror.data.Tmdb
        val d = kotlinx.coroutines.runBlocking { tm.details("tv", 95396) }
        val ep = kotlinx.coroutines.runBlocking { tm.season(95396, 1) }.first { it.n == 5 }
        val s = im.wills.mirror.data.Stream("Fake", "Fake", "One", "https://example.invalid/x.mkv", null, emptyMap(), null)
        ui { nav.push(Screen.Player(im.wills.mirror.ui.SourcesArgs(im.wills.mirror.data.img(ep.still), d.item.title, "S1 E5", 55, logo = im.wills.mirror.data.img(d.logo), type = "tv", imdb = d.imdbId, season = 1, episode = 5, stream = s, item = d.item))) }
        pause(4000); pic("next-0-loading-no-controls")
        ui { engines[0].seekTo(1_200_000); engines[0].onFirstFrame() }
        pause(1500); pic("next-1-playing-no-controls")
        down(); pause(600); pic("next-2-controls")
        fun playing() = nav.stack.last { !it.leaving }.screen as? Screen.Player
        /** Runs until episode [e]'s player is there, checking on every frame that something solid covers Home. */
        fun watch(e: Int, name: String) {
            val end = System.currentTimeMillis() + 30_000; var k = 0; var after = 0
            while (after < 25) {
                check(System.currentTimeMillis() < end) { "episode $e never started: ${nav.top.screen}" }
                pause(16)
                check(nav.stack.drop(1).any { it.vis.floatValue == 1f && !it.leaving }) { "Home shows through" }
                check(nav.stack.none { it.screen is Screen.Sources }) { "the source list turned up" }
                if (playing()?.args?.episode == e) after++
                if (k++ % 6 == 0) pic("$name-%02d".format(k / 6))
            }
        }
        key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT); key(android.view.KeyEvent.KEYCODE_DPAD_CENTER, gap = 16)
        watch(6, "next-3-by-button")
        check(engines[0].released && engines.size == 2)
        ui { engines[1].onFirstFrame() }; pause(500)
        // the credits: Up next counts down by itself, moving a little on every frame
        ui { engines[1].seekTo(engines[1].durationMs() - 20_000) }; pause(1500); pic("next-4-up-next")
        pause(4000); pic("next-5-up-next-later")
        watch(7, "next-6-by-itself")
        check(engines.size == 3)
        server.stop(0)
    }

    private fun find(v: android.view.View): android.view.SurfaceView? = when (v) {
        is android.view.SurfaceView -> v.takeIf { it.tag is LoadLine }
        is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
        else -> null
    }
}

/** The bar's sums, without an app around them. */
class PlayheadTest {
    @Test fun smooth() {
        val h = Playhead(); val dur = 100_000L
        // a player that only reports every quarter of a second (VLC): the bar still moves evenly
        var t = 0.0; val steps = ArrayList<Float>()
        var was = 0f
        for (f in 0 until 600) { t += 1000 / 60.0; h.move(1 / 60f, (t / 250).toLong() * 250, dur, 1f, 0); if (f > 120) steps += h.at - was; was = h.at }
        val even = 1000 / 60f / dur
        check(steps.all { it > even * .4f && it < even * 1.8f }) { "uneven: ${steps.min() / even}..${steps.max() / even}" }
        // a 10 s skip glides there: no single frame covers more than a fifth of the way
        val from = h.at; val goal = (t + 10_000).toLong(); var biggest = 0f; was = from
        for (f in 0 until 40) { h.move(1 / 60f, goal, dur, 0f, 0); biggest = maxOf(biggest, h.at - was); was = h.at }
        check(biggest < (goal / dur.toFloat() - from) * .2f && kotlin.math.abs(h.at - goal / dur.toFloat()) < .004f) { "$biggest ${h.at}" }
    }
}
