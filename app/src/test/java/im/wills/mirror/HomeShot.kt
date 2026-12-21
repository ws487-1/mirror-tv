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
 * Home (Collapsing cinema): at rest, the first row, the rows opened, deeper rows, back up. Live TMDB data.
 * Run: MIRROR_SHOTS=1 ./gradlew :app:testDebugUnitTest --tests '*HomeShot*'  (pictures in app/build/tour)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1920dp-h1080dp-mdpi")
open class HomeShot {
    @get:Rule(order = 0) val warm = object : org.junit.rules.ExternalResource() {
        override fun before() { listOf("java.nio.Buffer","java.nio.ByteBuffer","java.nio.CharBuffer","java.nio.ShortBuffer","java.nio.IntBuffer","java.nio.LongBuffer","java.nio.FloatBuffer","java.nio.DoubleBuffer","java.io.FileDescriptor","java.lang.ref.Reference","java.lang.String","java.lang.Integer","java.lang.Boolean","java.lang.Double","java.lang.Long").forEach { Class.forName(it) }; java.nio.ShortBuffer.allocate(1); java.nio.FloatBuffer.allocate(1); java.nio.IntBuffer.allocate(1); android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).eraseColor(0) }
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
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

    @Test fun home() {
        org.junit.Assume.assumeTrue(System.getenv("MIRROR_SHOTS") == "1")
        rule.mainClock.autoAdvance = false
        pause(2500)
        seed()
        pause(9000)
        ui { im.wills.mirror.update.Updater.later(); im.wills.mirror.data.Settings.trailerHome.value = -1 }; pause(800)
        shot("h01-rest-menu")
        down(); pause(1500); shot("h02-menu-explore")
        left(); pause(3500); shot("h03-first-row")
        right(2); pause(2500); shot("h04-first-row-moved")
        down(); pause(400); shot("h05-opening")
        pause(5000); shot("h06-open")
        down(); pause(5000); shot("h07-open-row3")
        down(); pause(5000); shot("h08-open-row4")
        up(3); pause(4000); shot("h09-back-at-rest")
        up(); pause(2500); shot("h10-menu-again")
    }
}
