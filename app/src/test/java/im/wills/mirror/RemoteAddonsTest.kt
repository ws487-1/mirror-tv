package im.wills.mirror

import android.os.Looper
import im.wills.mirror.data.Addons
import im.wills.mirror.data.RemoteAddons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap

/** The remote addon list against a small web server on this machine, with made-up addons. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RemoteAddonsTest {
    private val pages = ConcurrentHashMap<String, String>()
    private val server = ServerSocket(0)
    private val at = "http://127.0.0.1:${server.localPort}"
    private val app get() = RuntimeEnvironment.getApplication()
    private val names get() = Addons.list.map { it.name }

    @Before fun start() {
        Thread {
            while (!server.isClosed) runCatching {
                server.accept().use { c ->
                    val r = c.getInputStream().bufferedReader()
                    val path = r.readLine().split(" ")[1]
                    while (r.readLine().isNotEmpty()) Unit
                    val b = pages[path]?.toByteArray()
                    c.getOutputStream().write("HTTP/1.1 ${if (b == null) "404 No" else "200 OK"}\r\nContent-Length: ${b?.size ?: 0}\r\nConnection: close\r\n\r\n".toByteArray() + (b ?: ByteArray(0)))
                }
            }
        }.apply { isDaemon = true }.start()
        Addons.init(app); RemoteAddons.init(app)
        for (n in listOf("A", "B", "C")) addon(n)
    }
    @After fun stop() { server.close() }

    private fun addon(n: String, resources: String = "\"stream\"") { pages["/$n/manifest.json"] = """{"name":"$n","types":["movie"],"resources":[$resources]}""" }
    private fun link(n: String) = "$at/$n/manifest.json"
    private fun list(vararg n: String) { pages["/list"] = n.joinToString("\n") { link(it) } }

    /** Runs off the main thread, as in the app, while the main thread keeps going. */
    private fun <T> run(f: suspend () -> T): T {
        val d = CoroutineScope(Dispatchers.IO).async { f() }
        while (!d.isCompleted) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        return d.getCompleted()
    }
    private fun sync() = run { RemoteAddons.sync() }

    @Test fun follows() {
        run { Addons.add(link("C")) }
        list("A", "B")
        assertTrue(run { RemoteAddons.follow("$at/list") }.ok)
        assertEquals(listOf("A", "B", "C"), names)
        // edited: one gone, order changed; the one added by hand stays
        list("B"); sync(); assertEquals(listOf("B", "C"), names)
        // kept across a restart
        Addons.init(app); RemoteAddons.init(app)
        assertTrue(RemoteAddons.following.value); assertEquals(listOf(true, false), Addons.list.map { it.remote })
        list("A", "B"); sync(); assertEquals(listOf("A", "B", "C"), names)
        // the list takes over one added by hand
        list("C"); sync(); assertEquals(listOf("C"), names); list("A"); sync(); assertEquals(listOf("A"), names)
        run { Addons.add(link("B")) }
        RemoteAddons.stop(); assertEquals(listOf("B"), names); assertFalse(RemoteAddons.following.value)
        assertFalse(app.getSharedPreferences("addons", 0).all.toString().contains("/list"))
    }

    @Test fun troubleChangesNothing() {
        list("A", "B"); run { RemoteAddons.follow("$at/list") }
        for (bad in listOf(null, "", "\n\n", "# later", "<html><a href=\"https://x.com/manifest.json\">Sign in</a></html>", "{\"error\":\"rate limit\"}")) {
            if (bad == null) pages.remove("/list") else pages["/list"] = bad
            assertFalse("$bad", sync().ok); assertEquals("$bad", listOf("A", "B"), names)
        }
        // an addon that's down stays as it was
        list("A", "B"); pages.remove("/A/manifest.json")
        assertTrue(sync().retry); assertEquals(listOf("A", "B"), names)
        // replaced by a link that doesn't answer yet: the old one stays until it does
        list("D", "B"); sync(); assertEquals(listOf("B", "A"), names)
        addon("D"); assertFalse(sync().retry); assertEquals(listOf("D", "B"), names)
        // not a source addon: left out
        addon("E", "\"catalog\""); list("D", "E"); sync(); assertTrue("D" in names && "E" !in names)
        pages["/list"] = "none"; assertTrue(sync().ok); assertTrue(names.isEmpty())
    }

    @Test fun badAddressIsNotKept() {
        for (u in listOf("not an address", "$at/nothing", link("A"))) assertFalse(u, run { RemoteAddons.follow(u) }.ok)
        assertFalse(RemoteAddons.following.value); assertTrue(names.isEmpty())
    }

    @Test fun reset() {
        list("A"); run { RemoteAddons.follow("$at/list") }
        Addons.clear(); RemoteAddons.init(app)
        assertTrue(names.isEmpty()); assertFalse(RemoteAddons.following.value)
        Addons.init(app); assertTrue(names.isEmpty())
    }

    /** A one-off build with its own list: followed from first launch, and still after updating to a normal build. */
    @Test fun preset() {
        pages["/list"] = "nothing here yet" // no links yet
        RemoteAddons.init(app, "$at/list")
        assertTrue(RemoteAddons.following.value); assertFalse(sync().ok); assertTrue(names.isEmpty())
        list("A", "B"); assertTrue(sync().ok); assertEquals(listOf("A", "B"), names)
        // updated to a normal build, which has no address of its own
        Addons.init(app); RemoteAddons.init(app, "")
        assertTrue(RemoteAddons.following.value); assertEquals(listOf("A", "B"), names)
        list("C"); sync(); assertEquals(listOf("C"), names)
        // stopped by hand: opening the one-off build again doesn't bring it back
        RemoteAddons.stop(); RemoteAddons.init(app, "$at/list")
        assertFalse(RemoteAddons.following.value); assertTrue(names.isEmpty())
        // a copy with another address, over a box that follows one already: the new one wins
        RemoteAddons.init(app, "$at/other"); pages["/other"] = link("B"); sync(); assertEquals(listOf("B"), names)
        // a normal build on a new box follows nothing
        Addons.clear(); RemoteAddons.init(app, ""); assertFalse(RemoteAddons.following.value)
    }

    @Test fun readsAnyLayout() {
        val a = "https://a.example/k,1/manifest.json"; val b = "https://b.example/manifest.json"
        for (t in listOf("$a\n$b", "$a\r\n\r\n# note\r\n$b\r\n", "[\"$a\", \"$b\"]", "First: $a\n- $b,", "$a $b", "$a$b", "stremio://a.example/k,1/manifest.json\nb.example/manifest.json", "\uFEFF$a\n$b\n$a"))
            assertEquals(t, listOf(a, b), RemoteAddons.parse(t))
        assertNull(RemoteAddons.parse("hello there")); assertEquals(emptyList<String>(), RemoteAddons.parse("None\n"))
    }

    @Test fun gistAddresses() {
        val id = "0123456789abcdef0123456789abcdef"; val rev = "0123456789abcdef0123456789abcdef01234567"
        val raw = "https://gist.githubusercontent.com/me/$id/raw"
        assertEquals(listOf(raw), RemoteAddons.candidates("https://gist.github.com/me/$id"))
        assertEquals(listOf(raw), RemoteAddons.candidates("https://gist.github.com/me/$id#file-addons-txt"))
        assertEquals(listOf(raw), RemoteAddons.candidates("https://gist.github.com/me/$id/edit"))
        assertEquals(listOf("$raw/my%20addons.txt", raw), RemoteAddons.candidates("$raw/$rev/my%20addons.txt"))
        assertEquals(listOf("$raw/addons.txt", raw), RemoteAddons.candidates("$raw/addons.txt"))
        assertEquals(listOf("https://example.com/l.txt"), RemoteAddons.candidates("https://example.com/l.txt"))
    }
}
