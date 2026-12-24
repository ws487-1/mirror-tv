package im.wills.mirror

import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import im.wills.mirror.ui.Nav
import im.wills.mirror.ui.Screen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Guard for "one APK for Android 7 and up" (round 20): the real app is walked through its main screens on
 * Android 7.0 (API 24) and on a current Android (API 35). Any call that only exists on newer Android, a missing
 * fallback or a crash in the blur / font fallbacks fails this test. scripts/release.sh runs it before every release.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 35], qualifiers = "w1920dp-h1080dp-mdpi")
class Android7Smoke {
    @get:Rule(order = 0) val warm = object : org.junit.rules.ExternalResource() {
        override fun before() { listOf("java.nio.Buffer","java.nio.ByteBuffer","java.nio.CharBuffer","java.nio.ShortBuffer","java.nio.IntBuffer","java.nio.LongBuffer","java.nio.FloatBuffer","java.nio.DoubleBuffer","java.io.FileDescriptor","java.lang.ref.Reference").forEach { Class.forName(it) } }
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    private fun pause(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { rule.mainClock.advanceTimeBy(50); shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(25) }
    }
    private fun key(code: Int, n: Int = 1) = repeat(n) {
        val t = SystemClock.uptimeMillis()
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
            rule.activity.dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0))
        }
        pause(400)
    }
    private val nav: Nav get() = MainActivity::class.java.getDeclaredField("nav").apply { isAccessible = true }.get(rule.activity) as Nav
    private fun go(s: Screen) { rule.runOnUiThread { nav.push(s) }; pause(3000) }
    private fun home() { rule.runOnUiThread { nav.home() }; pause(1500) }

    @Test fun walkThrough() {
        rule.mainClock.autoAdvance = false
        // trailers build their ExoPlayer off the test's main thread under Robolectric; the app itself is unaffected
        rule.runOnUiThread {
            im.wills.mirror.data.Settings.run { listOf(trailerHome, trailerExplore, trailerDetails, trailerMore).forEach { it.value = -1 } }
        }
        // the greeting builds every page behind its words, which takes longer on a busy machine
        val t0 = System.currentTimeMillis()
        while (im.wills.mirror.ui.Greeting.phase.value != im.wills.mirror.ui.GreetPhase.Done && System.currentTimeMillis() - t0 < 60_000) pause(200)
        pause(1500); check(nav.side.extra.size == 4) { "pages built during the greeting: ${nav.side.extra.map { it.screen }}" }
        // the software blur and the static fonts, directly
        val b = android.graphics.Bitmap.createBitmap(300, 169, android.graphics.Bitmap.Config.ARGB_8888)
        im.wills.mirror.ui.SoftBlur.blurredBitmap(b, 7.5f)
        im.wills.mirror.ui.SoftBlur.blurredBitmap(b, 20f, 40, shadow = true)
        rule.runOnUiThread { im.wills.mirror.update.Updater.later() }
        // the side menu: every section shown behind it; Back lands on the one on show (v42)
        key(KeyEvent.KEYCODE_DPAD_LEFT); check(nav.side.open)
        repeat(4) { key(KeyEvent.KEYCODE_DPAD_DOWN); pause(1000) }; key(KeyEvent.KEYCODE_BACK); pause(800); check(!nav.side.open && nav.stack.size == 2 && nav.top.screen == Screen.Settings); home()
        // the original Home (Settings > Developer), then the usual one
        rule.runOnUiThread { im.wills.mirror.data.Settings.originalHome.value = true }; pause(1500); key(KeyEvent.KEYCODE_DPAD_LEFT); key(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        rule.runOnUiThread { im.wills.mirror.data.Settings.originalHome.value = false }; pause(1500)
        // Sides switched: into its buttons, down to Explore, back up to Home, back to the posters
        rule.runOnUiThread { im.wills.mirror.data.Settings.sidesSwitched.value = true }; pause(1500); key(KeyEvent.KEYCODE_BACK); key(KeyEvent.KEYCODE_DPAD_DOWN); pause(800); key(KeyEvent.KEYCODE_DPAD_UP); pause(800); key(KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.runOnUiThread { im.wills.mirror.data.Settings.sidesSwitched.value = false }; pause(1500)
        // Home: first row, the rows opened, back
        key(KeyEvent.KEYCODE_DPAD_RIGHT, 2); key(KeyEvent.KEYCODE_DPAD_DOWN, 2); pause(1500)
        key(KeyEvent.KEYCODE_DPAD_UP, 3)
        // the main pages
        go(Screen.Browse("explore")); key(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        // a fast run through both lists, then into the grid
        fun run(k: im.wills.mirror.ui.Key, n: Int) = repeat(n) { rule.runOnUiThread { nav.key(k) }; pause(50) }
        run(im.wills.mirror.ui.Key.Down, 10); run(im.wills.mirror.ui.Key.Right, 1); run(im.wills.mirror.ui.Key.Down, 25); pause(1500); key(KeyEvent.KEYCODE_DPAD_RIGHT); key(KeyEvent.KEYCODE_DPAD_DOWN, 2); home()
        go(Screen.Search); home()
        go(Screen.Browse("saved")); home()
        go(Screen.Settings); key(KeyEvent.KEYCODE_DPAD_DOWN, 4); home()
        // Details and Episodes of a series, if TMDB answers
        runCatching { kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", 95396) } }.getOrNull()?.let { d ->
            rule.runOnUiThread { nav.open(d.item, null) }; pause(4000)
            key(KeyEvent.KEYCODE_DPAD_DOWN, 3); home()
            go(Screen.Episodes(d.item)); key(KeyEvent.KEYCODE_DPAD_DOWN, 2); home()
        }
        // the player's preview (no stream): controls, info page, panels
        go(Screen.Player(im.wills.mirror.ui.SourcesArgs(null, "Preview", "", 100)))
        key(KeyEvent.KEYCODE_DPAD_CENTER); key(KeyEvent.KEYCODE_DPAD_UP); key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_RIGHT, 6); key(KeyEvent.KEYCODE_DPAD_CENTER); pause(1500); key(KeyEvent.KEYCODE_BACK)
        home()
        rule.runOnUiThread { im.wills.mirror.ui.Screensaver.active.value = true }; pause(2500)
        println("SMOKE sdk=${android.os.Build.VERSION.SDK_INT} ok, top=${nav.top.screen}")
    }
}
