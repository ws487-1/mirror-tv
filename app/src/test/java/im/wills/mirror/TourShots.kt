package im.wills.mirror

import android.graphics.Bitmap
import android.os.Looper
import android.view.KeyEvent
import android.os.SystemClock
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import im.wills.mirror.ui.Nav
import im.wills.mirror.ui.Screen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File

/**
 * Not a check: a tour of the real app (live TMDB data) that saves a 1920x1080 screenshot of each page.
 * Run on demand: ./gradlew :app:testDebugUnitTest --tests '*TourShots*' -Ptour  (pictures land in app/build/tour)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1920dp-h1080dp-mdpi")
class TourShots {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val out = File(System.getProperty("tourDir") ?: "build/tour").apply { mkdirs() }

    /** Lets real time pass (network, image decodes) while the UI keeps running frames. */
    fun pause(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16))
            rule.mainClock.advanceTimeBy(16)
            Thread.sleep(8)
        }
    }

    fun key(code: Int, times: Int = 1, gap: Long = 350) = repeat(times) {
        val t = SystemClock.uptimeMillis()
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
            rule.activity.dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0))
        }
        pause(gap)
    }
    fun right(n: Int = 1) = key(KeyEvent.KEYCODE_DPAD_RIGHT, n)
    fun left(n: Int = 1) = key(KeyEvent.KEYCODE_DPAD_LEFT, n)
    fun up(n: Int = 1) = key(KeyEvent.KEYCODE_DPAD_UP, n)
    fun down(n: Int = 1) = key(KeyEvent.KEYCODE_DPAD_DOWN, n)
    fun ok() = key(KeyEvent.KEYCODE_DPAD_CENTER)
    fun back() = key(KeyEvent.KEYCODE_BACK, gap = 700)

    val nav: Nav get() = MainActivity::class.java.getDeclaredField("nav").apply { isAccessible = true }.get(rule.activity) as Nav

    fun shot(name: String) {
        val bm = rule.onRoot().captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("TOUR shot $name ${bm.width}x${bm.height} top=${nav.top.screen}")
    }

    fun go(s: Screen, settle: Long = 6000) { rule.runOnUiThread { nav.push(s) }; pause(settle) }
    fun ui(f: () -> Unit) = rule.runOnUiThread(f)

    /** A lived-in profile: saved titles, a few things part watched (so Continue watching and Library have content). */
    fun seed() = kotlinx.coroutines.runBlocking {
        val tm = im.wills.mirror.data.Tmdb
        val saved = listOf("movie" to 693134, "tv" to 95396, "movie" to 872585, "tv" to 136315, "movie" to 157336, "tv" to 126308,
            "movie" to 335984, "tv" to 83867, "movie" to 545611, "tv" to 100088, "movie" to 329865, "tv" to 95480,
            "movie" to 414906, "tv" to 1396, "movie" to 76341, "tv" to 46648, "movie" to 1022789, "tv" to 94997)
        for ((t, id) in saved.reversed()) { val d = tm.details(t, id); ui { im.wills.mirror.data.Library.toggleSaved(d.item) } }
        val now = System.currentTimeMillis()
        // part-watched episodes and films
        for ((i, x) in listOf(Triple(95396, 2, 4), Triple(136315, 3, 6), Triple(83867, 2, 3)).withIndex()) {
            val d = tm.details("tv", x.first); val show = d.imdbId ?: d.item.title
            val ep = tm.season(x.first, x.second).first { it.n == x.third }
            ui {
                im.wills.mirror.data.Library.saveProgress(im.wills.mirror.data.Library.progressKey(show, x.second, x.third), im.wills.mirror.data.Library.Progress(900 + i * 400, 3200, 900, now - i * 3600_000L, false))
                im.wills.mirror.data.Library.saveLastEpisode(show, im.wills.mirror.data.Library.LastEp(x.second, x.third, ep.name, ep.still, ep.runtime, false))
                im.wills.mirror.data.Library.touchHistory(d.item, show)
            }
        }
        for ((i, id) in listOf(693134, 335984).withIndex()) {
            val d = tm.details("movie", id); val show = d.imdbId ?: d.item.title
            ui { im.wills.mirror.data.Library.saveProgress(show, im.wills.mirror.data.Library.Progress(2400 + i * 1500, 9600, 2400, now - (4 + i) * 3600_000L, false)); im.wills.mirror.data.Library.touchHistory(d.item, show) }
        }
    }

    @Test fun tour() {
        rule.mainClock.autoAdvance = false
        pause(2500)
        shot("00-greeting")
        seed()
        pause(9000)
        shot("01-home")
        // Home rail: posters, then the Home extension below
        left(); pause(2500); shot("02-home-poster-focused")
        right(3); pause(2500); shot("03-home-poster-focused-2")
        down(); pause(7000); shot("04-home-extension")
        down(2); pause(4000); shot("05-home-extension-rows")
        down(2); pause(4000); shot("06-home-extension-more")
        back(); pause(1500)
        // Details from the rail
        ok(); pause(7000); shot("10-details")
        down(); pause(1500); shot("11-details-buttons")
        down(4); pause(3000); shot("12-details-cast")
        down(); pause(4000); shot("13-details-more-like-this")
        up(); pause(500); ok(); pause(5000); shot("14-person")
        back(); pause(1500); back(); pause(2500)
        println("TOUR stack ${nav.stack.map { it.screen }}")
        ui { nav.home() }; pause(1500)
        // a series' Details and Episodes
        kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", 95396) }.let { d -> ui { nav.open(d.item, null) } }
        pause(7000); shot("15-details-series")
        go(Screen.Episodes(kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", 95396) }.item), 6000); shot("16-episodes")
        down(3); pause(2000); shot("17-episodes-focused")
        ui { nav.home() }; pause(1500)
        // Explore
        go(Screen.Browse("explore"), 7000); shot("20-explore")
        right(2); pause(3000); shot("21-explore-moved")
        down(); pause(3000); shot("22-explore-genres")
        down(); pause(3000); shot("23-explore-grid")
        ui { nav.home() }; pause(1500)
        go(Screen.Genre("Sci-Fi", "movie"), 7000); shot("24-genre-page")
        ui { nav.home() }; pause(1500)
        go(Screen.Genre("Crime", "tv"), 7000); shot("25-genre-page-series")
        ui { nav.home() }; pause(1500)
        // Search
        go(Screen.Search, 5000); shot("30-search")
        ui { nav.home() }; pause(1500)
        // Library
        go(Screen.Browse("saved"), 6000); shot("40-library")
        right(3); down(); pause(2500); shot("41-library-moved")
        ui { nav.home() }; pause(1500)
        // Settings
        go(Screen.Settings, 3000); shot("50-settings")
        for (i in 1..6) { down(); pause(1200); shot("5${i}-settings") }
        ui { nav.home() }; pause(1500)
        // Screensaver
        ui { im.wills.mirror.ui.Screensaver.active.value = true }; pause(8000); shot("60-screensaver")
    }
}
