package im.wills.mirror

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Screenshots of the real Explore page (live TMDB) into app/build/shots. Runs only with MIRROR_SHOTS=1 (needs network, ~1 min). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1920dp-h1080dp-mdpi")
class ExploreShot {
    // load the native graphics classes on the test thread first (a background decoder doing it aborts the JVM)
    @get:Rule(order = 0) val warm = object : org.junit.rules.ExternalResource() {
        override fun before() { listOf("java.nio.Buffer","java.nio.ByteBuffer","java.nio.CharBuffer","java.nio.ShortBuffer","java.nio.IntBuffer","java.nio.LongBuffer","java.nio.FloatBuffer","java.nio.DoubleBuffer","java.io.FileDescriptor","java.lang.ref.Reference","java.lang.String","java.lang.Integer","java.lang.Boolean","java.lang.Double","java.lang.Long").forEach { Class.forName(it) }; java.nio.ShortBuffer.allocate(1); java.nio.FloatBuffer.allocate(1); java.nio.IntBuffer.allocate(1); android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).eraseColor(0) }
    }
    @get:Rule(order = 1) val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<MainActivity>()

    private fun pause(ms: Long) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { rule.mainClock.advanceTimeBy(100); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(100) } }
    private fun shot(name: String) {
        im.wills.mirror.update.Updater.offer.value = null
        val bm = rule.onRoot().captureToImage().asAndroidBitmap()
        val f = java.io.File("build/shots").apply { mkdirs() }.resolve("$name.png")
        f.outputStream().use { bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun nav(): im.wills.mirror.ui.Nav { val f = MainActivity::class.java.getDeclaredField("nav"); f.isAccessible = true; return f.get(rule.activity) as im.wills.mirror.ui.Nav }
    private fun key(k: im.wills.mirror.ui.Key, n: Int = 1) = repeat(n) { rule.runOnUiThread { nav().key(k) }; pause(400) }

    @org.junit.Before fun only() { org.junit.Assume.assumeTrue("set MIRROR_SHOTS=1 to run", System.getenv("MIRROR_SHOTS") != null) }

    @Test fun net() {
        pause(3000)
        val g = im.wills.mirror.data.Genres.all[0]
        val t0 = System.currentTimeMillis()
        val r = kotlinx.coroutines.runBlocking { runCatching { im.wills.mirror.data.Tmdb.explorePage(im.wills.mirror.data.Genres.defs(g, 0, "all"), 1) } }
        println("NETTEST ms " + (System.currentTimeMillis() - t0))
        val f = im.wills.mirror.data.Endless({ p -> im.wills.mirror.data.Tmdb.explorePage(im.wills.mirror.data.Genres.defs(g, 1, "all"), p) })
        rule.runOnUiThread { f.more() }
        pause(8000)
        println("NETTEST endless " + f.items.size + " failed=" + f.failed + " loading=" + f.loading)
        println("NETTEST " + r.map { it.items.size }.exceptionOrNull()?.toString() + " " + r.getOrNull()?.items?.size)
    }

    @Test fun castPage() {
        rule.mainClock.autoAdvance = false
        pause(9000)
        im.wills.mirror.ui.Greeting.skip()
        pause(2000)
        for ((type, id) in listOf("movie" to 335984, "tv" to 95396)) {
            val d = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details(type, id) }
            println("CREW $type $id directors=${d.directors} writers=${d.writers}")
            rule.runOnUiThread { nav().push(im.wills.mirror.ui.Screen.Details(d.item)) }
            pause(9000)
            key(im.wills.mirror.ui.Key.Down, 3); pause(5000)
            shot("cast-$type")
            key(im.wills.mirror.ui.Key.Back); pause(3000)
        }
    }

    @Test fun explore() {
        rule.mainClock.autoAdvance = false
        pause(9000)
        im.wills.mirror.ui.Greeting.skip()
        pause(2000)
        rule.runOnUiThread { nav().push(im.wills.mirror.ui.Screen.Browse("explore")) }
        pause(12000)
        shot("explore-1-genres")
        key(im.wills.mirror.ui.Key.Down, 3); pause(5000)
        shot("explore-2-genre-moved")
        key(im.wills.mirror.ui.Key.Right); key(im.wills.mirror.ui.Key.Down); pause(8000)
        shot("explore-3-subs")
        key(im.wills.mirror.ui.Key.Right); pause(6000)
        shot("explore-4-grid")
        key(im.wills.mirror.ui.Key.Down); pause(3000)
        shot("explore-5-row2")
        key(im.wills.mirror.ui.Key.Down); pause(6000)
        shot("explore-6-page2")
        key(im.wills.mirror.ui.Key.Back); key(im.wills.mirror.ui.Key.Up, 5); pause(2000)
        shot("explore-7-types")
    }

    /** v40's longer list: the sub-genre column scrolls, and every genre and type finds something. */
    @Test fun longList() {
        rule.mainClock.autoAdvance = false
        pause(7000); im.wills.mirror.ui.Greeting.skip(); pause(1500)
        rule.runOnUiThread { nav().push(im.wills.mirror.ui.Screen.Browse("explore")) }; pause(6000)
        shot("long-1")
        key(im.wills.mirror.ui.Key.Right); key(im.wills.mirror.ui.Key.Down, 22); pause(4000); shot("long-2-scrolled")
        key(im.wills.mirror.ui.Key.Down, 14); pause(3000); shot("long-3-end")
        key(im.wills.mirror.ui.Key.Left); pause(3000); shot("long-4-back-to-genres")
    }

    @Test fun everyList() {
        val G = im.wills.mirror.data.Genres
        val empty = java.util.Collections.synchronizedList(ArrayList<String>())
        kotlinx.coroutines.runBlocking {
            val gate = kotlinx.coroutines.sync.Semaphore(8)
            for (g in G.all) for (pick in 0 until G.sorts.size + g.subs.size) for (t in listOf("all", "tv")) if (t == "all" || g.tvKeyword != null) launch(kotlinx.coroutines.Dispatchers.IO) {
                gate.acquire()
                try {
                    var r = runCatching { im.wills.mirror.data.Tmdb.explorePage(G.defs(g, pick, t), 1) }
                    if (r.isFailure) { kotlinx.coroutines.delay(1500); r = runCatching { im.wills.mirror.data.Tmdb.explorePage(G.defs(g, pick, t), 1) } }
                    if ((r.getOrNull()?.items?.size ?: -1) < 6) empty += "${g.name} / ${G.pickName(g, pick)} / $t: ${r.getOrNull()?.items?.size ?: r.exceptionOrNull()}"
                } finally { gate.release() }
            }
        }
        println("GENRES ${G.all.size} genres, ${G.all.sumOf { it.subs.size }} sub-genres; short lists: ${empty.size}"); empty.sorted().forEach { println("GENRES $it") }
    }
}
