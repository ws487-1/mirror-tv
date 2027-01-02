package im.wills.mirror

import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import im.wills.mirror.ui.GreetPhase
import im.wills.mirror.ui.Greeting
import im.wills.mirror.ui.Nav
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** Mirror opened with no internet: it must never close, say so, keep trying, and carry on by itself once the connection is back. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [24, 35], qualifiers = "w1920dp-h1080dp-mdpi")
abstract class OfflineTest(private val before: Boolean) {
    @Volatile private var offline = true
    /** Uncaught exceptions on any thread: each of these closes the app on a box. */
    private val crashes = java.util.Collections.synchronizedList(ArrayList<Throwable>())
    @get:Rule(order = 0) val cut = object : org.junit.rules.TestWatcher() {
        private val usual = ProxySelector.getDefault()
        override fun starting(d: org.junit.runner.Description) {
            listOf("java.nio.Buffer", "java.nio.ByteBuffer", "java.nio.CharBuffer", "java.nio.ShortBuffer", "java.nio.IntBuffer", "java.nio.LongBuffer", "java.nio.FloatBuffer", "java.nio.DoubleBuffer", "java.io.FileDescriptor", "java.lang.ref.Reference").forEach { Class.forName(it) }
            // nothing listens on port 1: refused at once, like a box with no network. The app has built its clients by now, so they're changed in place.
            val cutOff = object : ProxySelector() {
                override fun select(u: URI): List<Proxy> = if (offline) listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1))) else usual.select(u)
                override fun connectFailed(u: URI?, a: SocketAddress?, e: java.io.IOException?) {}
            }
            val tm = im.wills.mirror.data.Tmdb
            val api = tm.javaClass.getDeclaredMethod("getApi").apply { isAccessible = true }.invoke(tm) as okhttp3.OkHttpClient
            for (c in listOf(tm.http, api)) {
                okhttp3.OkHttpClient::class.java.getDeclaredField("proxySelector").apply { isAccessible = true }.set(c, cutOff)
                c.connectionPool.evictAll()
            }
            // the lists Home opens on are still on the box from last time, but nothing else is: Home gets further before it needs the network
            if (before) {
                offline = false
                kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.home() }
                offline = true
                listOf(tm.http, api).forEach { it.connectionPool.evictAll() } // no connection survives being unplugged
                im.wills.mirror.data.Tmdb.run { trim(); javaClass.getDeclaredField("homeCache").apply { isAccessible = true }.set(this, null) }
            }
            // one title in the Library, as on any box in use: its page is built behind the greeting and gets that title ready
            im.wills.mirror.data.Library.run { if (saved.isEmpty()) toggleSaved(im.wills.mirror.data.Item(693134, "movie", "Dune: Part Two", "2024", "", null, null, 8.1, emptyList(), emptyList())) }
            Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        }
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    /** Real time for the network; [fast]: how much quicker the app's clock runs meanwhile. */
    private fun pause(ms: Long, fast: Int = 1) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { rule.mainClock.advanceTimeBy(25L * fast); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(25L * fast)); Thread.sleep(25) }
    }
    private fun until(what: String, max: Long = 60_000, fast: Int = 1, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + max
        while (!ok()) { check(System.currentTimeMillis() < end) { "waited too long for: $what (${Greeting.phase.value}, prepared ${Greeting.prepared.value}, cut ${im.wills.mirror.ui.Offline.atLaunch.value}, home ${im.wills.mirror.data.Tmdb.peekHome()?.size}, pages ${nav.side.extra.size}, message ${says("Can't connect")}, stopped ${says("stopped trying")}, connecting ${says("Connecting")})" }; pause(100, fast) }
    }
    private fun says(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun ok() {
        val t = android.os.SystemClock.uptimeMillis()
        rule.runOnUiThread { for (a in 0..1) rule.activity.dispatchKeyEvent(android.view.KeyEvent(t, t + 40 * a, a, android.view.KeyEvent.KEYCODE_DPAD_CENTER, 0)) }
        pause(100)
    }
    private val nav: Nav get() = MainActivity::class.java.getDeclaredField("nav").apply { isAccessible = true }.get(rule.activity) as Nav
    private fun opened() = Greeting.phase.value == GreetPhase.Done && im.wills.mirror.data.Tmdb.peekHome() != null && !says("Can't connect") && nav.side.extra.size == 4

    @Test fun saysSoAndComesBack() {
        rule.mainClock.autoAdvance = false
        im.wills.mirror.data.Settings.saverAfter.value = 0 // left alone this long, the screensaver would take the press
        until("the message") { says("Can't connect") }
        check(says("Trying again in"))
        rule.onNodeWithContentDescription("Retry").assertIsFocused() // the button, as anything outside Mirror sees it (ui/Outside.kt)
        if (System.getenv("MIRROR_SHOTS") != null && android.os.Build.VERSION.SDK_INT > 30) {
            pause(1000)
            val b = rule.onRoot().captureToImage().asAndroidBitmap()
            java.io.File("build/tour").apply { mkdirs() }.resolve("offline-$before.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        // a try that fails keeps the message
        ok(); check(says("Can't connect")); until("the countdown again") { says("Trying again in") }
        if (before) {
            // back within the five minutes: Mirror notices by itself, greets again and opens whole
            offline = false
            until("Mirror to open by itself", 90_000, fast = 4) { opened() }
        } else {
            until("the tries to stop", 90_000, fast = 40) { says("stopped trying") }
            offline = false
            pause(3000, fast = 40); check(says("stopped trying")) { "it should wait for Retry" }
            ok()
            until("Mirror to open after Retry") { opened() }
        }
        check(crashes.isEmpty()) { "Mirror would have closed: ${crashes.first().stackTraceToString()}" }
        println("OFFLINE before=$before ok")
    }
}

/** Each its own class, so nothing is left over from the other (the app's objects live as long as the process). */
class OfflineFirstTimeTest : OfflineTest(before = false)
class OfflineOpenedBeforeTest : OfflineTest(before = true)
