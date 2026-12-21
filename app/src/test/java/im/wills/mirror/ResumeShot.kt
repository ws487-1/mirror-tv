package im.wills.mirror

import im.wills.mirror.ui.Screen
import org.junit.Test

/** Continue watching goes straight to the title. Run as HomeShot. */
class ResumeShot : ShotBase() {
    /** OK on Continue watching: the stream from last time plays straight away; without one, the sources. */
    @Test fun resume() {
        org.junit.Assume.assumeTrue(System.getenv("MIRROR_SHOTS") == "1")
        val lib = im.wills.mirror.data.Library
        rule.mainClock.autoAdvance = false
        pause(2500); seed(); pause(8000)
        ui { im.wills.mirror.update.Updater.later(); im.wills.mirror.data.Settings.trailerHome.value = -1 }
        left(); pause(1000); ok(); pause(2500)
        check(nav.top.screen is Screen.Sources) { "${nav.top.screen}" }; shot("r01-sources")
        back(); pause(1500); check(nav.top.screen is Screen.Home); shot("r02-back")
        // the title under focus has a stream from last time (from two months ago would do: the default is Always)
        val h = lib.history().first()
        val le = lib.lastEpisode(h.show)
        val made = FakeEngine()
        im.wills.mirror.ui.PlayerHooks.engine = { _, _ -> made }
        ui {
            im.wills.mirror.data.Addons.list += im.wills.mirror.data.Addon("http://127.0.0.1:9/manifest.json", "Test", listOf("movie", "series"), true, null)
            lib.saveLastStream(if (le != null) lib.progressKey(h.show, le.season, le.episode) else h.show, im.wills.mirror.data.Stream("Test", "2160p", "file", "http://127.0.0.1:9/a.mkv", null, emptyMap()))
        }
        ok(); pause(300); shot("r03-on-the-way"); pause(2500)
        val p = nav.top.screen
        check(p is Screen.Player && p.args.lastLink) { "$p" }; shot("r04-player")
        im.wills.mirror.ui.PlayerHooks.engine = null
        println("TOUR resume done")
    }
}
