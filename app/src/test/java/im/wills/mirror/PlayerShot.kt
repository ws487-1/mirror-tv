package im.wills.mirror

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import im.wills.mirror.ui.Engine
import im.wills.mirror.ui.Key
import im.wills.mirror.ui.PlayInfo
import im.wills.mirror.ui.SubCue
import im.wills.mirror.ui.TrackOpt
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A stand-in engine: tracks, delays and info like a real one, the clock moving while it plays. */
class FakeEngine : Engine {
    override val name = "ExoPlayer"
    override val scalesItself = true
    var at = 0L; private var t0 = System.currentTimeMillis()
    var audioSel = "0"; var subSel = "off"; var aDelay = 0; var sDelay = 0; var rate = 1f; var released = false
    override fun view(ctx: android.content.Context) = android.view.View(ctx).apply { setBackgroundColor(0xFF1A2228.toInt()) }
    override fun positionMs(): Long { if (playing) { val n = System.currentTimeMillis(); at += ((n - t0) * rate).toLong(); t0 = n } else t0 = System.currentTimeMillis(); return at }
    override fun durationMs() = 55 * 60_000L + 16_000
    override fun buffering() = false
    override var playing = true
    override fun seekTo(ms: Long) { at = ms }
    override fun audio() = listOf(TrackOpt("0", "English", audioSel == "0", "TrueHD · 7.1 · 48 kHz"), TrackOpt("1", "English", audioSel == "1", "Dolby Digital · 5.1 · 48 kHz"), TrackOpt("2", "English · Commentary", audioSel == "2", "AAC · Stereo · 48 kHz"))
    override fun subs() = listOf(TrackOpt("off", "Off", subSel == "off")) + listOf("English" to "Embedded · SRT", "English · SDH" to "Embedded · PGS", "Spanish" to "Embedded · SRT", "French" to "Embedded · SRT").mapIndexed { n, (l, d) -> TrackOpt("$n", l, subSel == "$n", d) }
    override fun selectAudio(id: String) { audioSel = id }
    override fun selectSub(id: String) { subSel = id; onCues(if (id == "off") emptyList() else listOf(SubCue("You're not supposed to be in here.\nThis floor is restricted."))) }
    override fun setSpeed(s: Float) { rate = s }
    override fun setFit(mode: Int) {}
    override fun aspect() = 0f
    override fun info() = PlayInfo(name, "HEVC", 3840, 2160, 23.976f, "HDR10", "TrueHD", 8, 48000, "English", "Passthrough when the TV takes it", 24_000, at + 24_000, 42_000_000, 0, 61_000_000)
    override fun setAudioDelay(ms: Int) { aDelay = ms }
    override fun setSubDelay(ms: Int) { sDelay = ms }
    override fun release() { released = true }
    override var onFirstFrame: () -> Unit = {}
    override var onError: (String, Boolean) -> Unit = { _, _ -> }
    override var onCues: (List<SubCue>) -> Unit = {}
}

/** Screenshots of the new player with a stand-in engine into app/build/shots/player. MIRROR_SHOTS=1 (needs network). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1920dp-h1080dp-mdpi")
class PlayerShot {
    @get:Rule(order = 0) val warm = object : org.junit.rules.ExternalResource() {
        override fun before() { listOf("java.nio.Buffer","java.nio.ByteBuffer","java.nio.CharBuffer","java.nio.ShortBuffer","java.nio.IntBuffer","java.nio.LongBuffer","java.nio.FloatBuffer","java.nio.DoubleBuffer","java.io.FileDescriptor","java.lang.ref.Reference","java.lang.String","java.lang.Integer","java.lang.Boolean","java.lang.Double","java.lang.Long").forEach { Class.forName(it) }; java.nio.ShortBuffer.allocate(1); java.nio.FloatBuffer.allocate(1); java.nio.IntBuffer.allocate(1); android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).eraseColor(0) }
    }
    @get:Rule(order = 1) val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<MainActivity>()

    private fun pause(ms: Long) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { rule.mainClock.advanceTimeBy(100); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(100) } }
    private fun shot(name: String) {
        im.wills.mirror.update.Updater.offer.value = null
        val bm = rule.onRoot().captureToImage().asAndroidBitmap()
        val f = java.io.File("build/shots/player").apply { mkdirs() }.resolve("$name.png")
        f.outputStream().use { bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        println("SHOT $name")
    }
    private fun nav(): im.wills.mirror.ui.Nav { val f = MainActivity::class.java.getDeclaredField("nav"); f.isAccessible = true; return f.get(rule.activity) as im.wills.mirror.ui.Nav }
    private fun key(k: Key, n: Int = 1) = repeat(n) { rule.runOnUiThread { nav().key(k) }; pause(450) }

    @org.junit.Before fun only() { org.junit.Assume.assumeTrue("set MIRROR_SHOTS=1 to run", System.getenv("MIRROR_SHOTS") != null) }

    @Test fun player() {
        rule.mainClock.autoAdvance = false
        var fake: FakeEngine? = null
        im.wills.mirror.ui.PlayerHooks.engine = { _, _ -> FakeEngine().also { fake = it } }
        pause(9000)
        im.wills.mirror.ui.Greeting.skip()
        pause(2000)
        val d = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", 95396) }
        val ep = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.season(95396, 1) }.first { it.n == 5 }
        val s = im.wills.mirror.data.Stream("Torrentio", "Torrentio\n4K HDR", "Severance.S01E05.2160p.REMUX.HDR.TrueHD.7.1.mkv\n💾 61.2 GB", "https://example.invalid/x.mkv", null, emptyMap(), 61_200_000_000L)
        val args = im.wills.mirror.ui.SourcesArgs(im.wills.mirror.data.img(ep.still), d.item.title, "S1 E5 · ${ep.name}", ep.runtime, logo = im.wills.mirror.data.img(d.logo),
            still = im.wills.mirror.data.img(ep.still), type = "tv", imdb = d.imdbId, season = 1, episode = 5, stream = s, item = d.item)
        rule.runOnUiThread { nav().push(im.wills.mirror.ui.Screen.Player(args)) }
        pause(5000)
        fake!!.seekTo(21 * 60_000L + 4000)
        rule.runOnUiThread { fake!!.onFirstFrame() }
        key(Key.Down); pause(2500)
        shot("p01-controls")
        key(Key.Right, 3); pause(800); shot("p02-focus-subtitles")
        key(Key.Up); key(Key.Right, 3); pause(300); shot("p03-seeking")
        key(Key.Down); key(Key.Ok); pause(800); shot("p04-paused-controls")
        key(Key.Back); pause(1500); shot("p05-paused-hidden")
        key(Key.Ok); pause(500)
        // subtitles panel
        key(Key.Right, 3); key(Key.Ok); pause(800); shot("p06-subtitles-panel")
        key(Key.Down); key(Key.Ok); pause(500); key(Key.Right); key(Key.Right); key(Key.Ok, 3); pause(500); shot("p07-subtitles-delay")
        key(Key.Down); key(Key.Ok); key(Key.Down, 2); key(Key.Right); key(Key.Ok); pause(600); shot("p08-subtitles-size-box")
        key(Key.Back); pause(800); shot("p09-subtitle-on-screen")
        // audio
        key(Key.Down); pause(300); key(Key.Right); key(Key.Ok); pause(800); shot("p10-audio-panel")
        key(Key.Right); key(Key.Ok, 2); key(Key.Down); pause(500); shot("p11-audio-delay-output")
        key(Key.Back)
        // streams (no addons in the test)
        key(Key.Right); key(Key.Ok); pause(800); shot("p12-streams-panel"); key(Key.Back)
        // info
        key(Key.Right, 2); key(Key.Ok); pause(1200); shot("p13-info"); key(Key.Back)
        // cog
        key(Key.Right); pause(400); shot("p14-focus-cog"); key(Key.Ok); pause(800); shot("p15-playback-panel")
        key(Key.Down); key(Key.Right); key(Key.Ok); pause(500); shot("p16-playback-zoom"); key(Key.Left); key(Key.Ok); key(Key.Back)
        println("CHECK aDelay=${fake!!.aDelay} sDelay=${fake!!.sDelay} sub=${fake!!.subSel} speed=${fake!!.rate}")
        // skip intro: jump into IntroDB's intro if this episode has one
        val segs = kotlinx.coroutines.runBlocking { im.wills.mirror.data.IntroDb.segments(d.imdbId, 1, 5) }
        println("SEGS intro=${segs?.intro?.start}-${segs?.intro?.end} outro=${segs?.outro?.start}")
        segs?.intro?.let { fake!!.seekTo((it.start * 1000 + 1500).toLong()) }
        key(Key.Back); pause(2500); shot("p17-skip-intro")
        key(Key.Down); pause(1000); shot("p18-skip-intro-with-controls")
        key(Key.Back); pause(800)
        fake!!.seekTo(fake!!.durationMs() - 25_000); pause(3500); shot("p19-up-next")
        pause(3000); shot("p20-up-next-later")
    }

    @Test fun episodes() {
        rule.mainClock.autoAdvance = false
        var fake: FakeEngine? = null
        im.wills.mirror.ui.PlayerHooks.engine = { _, _ -> FakeEngine().also { fake = it } }
        pause(9000)
        im.wills.mirror.ui.Greeting.skip()
        pause(2000)
        val d = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", 95396) }
        val ep = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.season(95396, 1) }.first { it.n == 5 }
        val s = im.wills.mirror.data.Stream("Torrentio", "Torrentio\n4K HDR", "Severance.S01E05.2160p.REMUX.mkv", "https://example.invalid/x.mkv", null, emptyMap(), 61_200_000_000L)
        val args = im.wills.mirror.ui.SourcesArgs(im.wills.mirror.data.img(ep.still), d.item.title, "S1 E5 · ${ep.name}", ep.runtime, logo = im.wills.mirror.data.img(d.logo),
            still = im.wills.mirror.data.img(ep.still), type = "tv", imdb = d.imdbId, season = 1, episode = 5, stream = s, item = d.item)
        rule.runOnUiThread { nav().push(im.wills.mirror.ui.Screen.Player(args)) }
        pause(5000)
        fake!!.seekTo(21 * 60_000L + 4000)
        rule.runOnUiThread { fake!!.onFirstFrame() }
        key(Key.Down); pause(2500)
        key(Key.Right, 3); pause(800); shot("e01-episodes-button")
        key(Key.Ok); pause(2500); shot("e02-side-list")
        key(Key.Down); pause(1500); shot("e03-next-focused")
        key(Key.Down, 3); pause(1500); shot("e04-scrolled")
        key(Key.Up, 9); pause(800); shot("e05-season-tabs")
        key(Key.Right); pause(3000); shot("e06-season-2")
        key(Key.Ok); pause(1500); shot("e07-season-2-first")
        key(Key.Back); pause(1200); shot("e08-closed")
    }
}
