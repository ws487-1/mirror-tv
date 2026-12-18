package im.wills.mirror

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.memory.MemoryCache
import coil3.request.Options
import im.wills.mirror.ui.Crossfade
import im.wills.mirror.ui.Images
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Will (round 13): the artwork must change as fast as focus moves, on every page. This renders the shared art layer
 * (the one every page's hero/background uses), changes its title every 60 ms like a held remote key, and reads the
 * pixels each frame: the new title's art must show at once and be fully there before the next step.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-mdpi")
class ArtSpeedTest {
    @get:Rule val rule = createComposeRule()

    private val full = AtomicInteger()
    private val small = AtomicInteger()
    private fun url(i: Int) = "https://image.tmdb.org/t/p/original/art$i.jpg"
    // a distinct pure colour per title: red level i*12, so the mix of two titles can be measured
    private fun level(i: Int) = 20 + (i % 18) * 12

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        Images.app = ctx
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(ctx)
                .components {
                    add(Fetcher.Factory<coil3.Uri> { data, options, _ ->
                        Fetcher {
                            val s = data.toString()
                            if ("/w300/" !in s) full.incrementAndGet() else small.incrementAndGet()
                            val i = Regex("art(\\d+)").find(s)!!.groupValues[1].toInt()
                            val w = options.size.width.let { if (it is coil3.size.Dimension.Pixels) it.px else 64 }.coerceAtMost(320)
                            val h = options.size.height.let { if (it is coil3.size.Dimension.Pixels) it.px else 36 }.coerceAtMost(180)
                            val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(level(i), 0, 0)) }
                            ImageFetchResult(bm.asImage(), false, DataSource.NETWORK)
                        }
                    })
                }
                .memoryCache { MemoryCache.Builder().maxSizeBytes(64L * 1024 * 1024).build() }
                .build()
        )
    }

    private fun red(): Int {
        val pm = rule.onNodeWithTag("art").captureToImage().toPixelMap()
        return (pm[pm.width / 2, pm.height / 2].red * 255).toInt()
    }

    @Test fun artKeepsUpWithFastScrolling() = burst("original")
    /** Library's art card asks for the w780 file; it must still find the quick art the page warmed from the original url. */
    @Test fun smallerArtFileKeepsUpToo() = burst("w780")

    private fun burst(res: String) {
        val n = 12
        // the pages warm the small art of every title in view up front
        runBlocking { for (i in 0 until n) Images.quick(url(i)) }

        var u by mutableStateOf(url(0))
        rule.setContent { Box(Modifier.size(480.dp, 270.dp).testTag("art")) { Crossfade(u.replace("/original/", "/$res/"), Modifier.fillMaxSize()) } }
        rule.mainClock.autoAdvance = false
        Images.clock = { rule.mainClock.currentTime }
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle(); rule.mainClock.advanceTimeBy(1500)

        // one press from rest: a short soft fade, fully there well before a person could press again
        rule.runOnUiThread { u = url(1) }
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(150)
        val single = abs(red() - level(1))
        assertTrue("one press: new art must be fully there within 150 ms (off by $single)", single <= 3)
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle(); rule.mainClock.advanceTimeBy(1000)

        val report = StringBuilder()
        var burstStart = 0
        var worstAtStepEnd = 0
        var worstFirstFrames = 1f
        for (step in 2..31) {
            val i = step % n; val prev = (step - 1) % n
            rule.runOnUiThread { u = url(i) }
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame()
            val r2 = red() // ~33 ms after the key
            // share of the new title's colour two frames in
            val share = if (abs(r2 - level(i)) <= 3) 1f else 0f
            rule.mainClock.advanceTimeBy(60 - 32)
            val rEnd = red()
            val off = abs(rEnd - level(i))
            // the first press of a burst is a single press (its soft fade is checked above); every step after it must be exact
            if (step == 2) burstStart = full.get()
            if (step > 2) { worstAtStepEnd = maxOf(worstAtStepEnd, off); worstFirstFrames = minOf(worstFirstFrames, share) }
            report.append("step $step: target ${level(i)} at 33ms ${r2} at 60ms ${rEnd}\n")
        }
        val burstFull = full.get() - burstStart
        // focus rests: the full image arrives
        rule.mainClock.advanceTimeBy(800); rule.waitForIdle(); rule.mainClock.advanceTimeBy(800)
        val restOff = abs(red() - level(31 % n))
        println(report)
        println("full decodes while scrolling: $burstFull, rest off=$restOff, worst 60ms off=$worstAtStepEnd, worst 33ms share=$worstFirstFrames")
        assertTrue("new art must be on screen by the next key (60 ms): off by $worstAtStepEnd\n$report", worstAtStepEnd <= 3)
        assertTrue("new art must start showing within two frames\n$report", worstFirstFrames >= 1f)
        assertTrue("no full-size decodes while focus is moving: $burstFull", burstFull == 0)
        assertTrue("art must settle on the focused title: off by $restOff", restOff <= 3)
    }
}
