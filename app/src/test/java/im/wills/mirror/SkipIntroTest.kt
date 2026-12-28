package im.wills.mirror

import im.wills.mirror.data.IntroDb
import im.wills.mirror.ui.Greeting
import im.wills.mirror.ui.PlayerHooks
import im.wills.mirror.ui.Screen
import im.wills.mirror.ui.SourcesArgs
import org.junit.Test

/** Skip intro (v46): 10 s on its own, then out of the way; there again, and selectable, whenever the controls show during the intro. */
class SkipIntroTest : ShotBase() {
    private fun pic(name: String) { if (System.getenv("MIRROR_SHOTS") != null) shot(name) }

    @Test fun skipIntro() {
        rule.mainClock.autoAdvance = false
        pause(6000); ui { Greeting.skip() }; pause(1500)
        val tm = im.wills.mirror.data.Tmdb
        val d = kotlinx.coroutines.runBlocking { tm.details("tv", 95396) }
        val seg = checkNotNull(kotlinx.coroutines.runBlocking { IntroDb.segments(d.imdbId, 1, 2) }?.intro) { "IntroDB has no intro for the test episode" }
        val f = FakeEngine()
        val art = java.io.File("/tmp/frame.jpg").takeIf { it.exists() }?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
        PlayerHooks.engine = { _, _ -> object : im.wills.mirror.ui.Engine by f {
            override fun view(ctx: android.content.Context) = android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; if (art != null) setImageBitmap(art) }
        } }
        val s = im.wills.mirror.data.Stream("Fake", "Fake", "One", "https://example.invalid/x.mkv", null, emptyMap(), null)
        ui { nav.push(Screen.Player(SourcesArgs(null, d.item.title, "S1 E2", 55, logo = im.wills.mirror.data.img(d.logo), type = "tv", imdb = d.imdbId, season = 1, episode = 2, stream = s, item = d.item))) }
        pause(4000)
        val start = (seg.start * 1000).toLong(); val end = (seg.end * 1000).toLong()
        fun inIntro() = f.at in start until end - 2000
        /** Leaves the intro and comes back to it with the controls down: the 10 s start again. */
        fun enter() { ui { f.seekTo(start - 60_000) }; pause(1500); ui { f.seekTo(start + 500) } }
        ui { f.seekTo(start - 60_000); f.onFirstFrame() }

        // on its own: OK skips
        enter(); pause(4000); pic("skip-1-line-filling"); ok(); pause(300)
        check(f.at >= end) { "OK should skip while the button shows: ${f.at}" }

        // left alone it goes after 10 s, and OK is the pause button again
        enter(); pause(13_000); pic("skip-2-gone")
        ok(); pause(600)
        check(inIntro() && !f.playing) { "after 10 s OK should pause, not skip: at ${f.at} playing ${f.playing}" }
        pic("skip-3-controls-after-10s-paused")

        // the controls are up: two presses above Play it can be selected, back down again, and OK skips
        up(2); pause(400); pic("skip-4-selected"); down(2); check(inIntro())
        ok(); pause(300); check(f.playing) { "back on Play, OK should play" }
        ok(); up(2); ok(); pause(600)
        check(f.at >= end && f.playing) { "OK on the selected button should skip and play on: ${f.at} ${f.playing}" }
        pic("skip-5-skipped")

        // the intro ends while it's selected: focus goes back to Play and nothing is stuck
        enter(); pause(600); down(); up(2); ui { f.seekTo(end + 5000) }; pause(1000); pic("skip-6-intro-over")
        ok(); pause(300); check(!f.playing) { "focus should be on Play once the intro is over" }
    }
}
