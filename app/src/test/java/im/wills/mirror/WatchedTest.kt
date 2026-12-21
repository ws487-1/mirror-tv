package im.wills.mirror

import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Library.LastEp
import im.wills.mirror.data.Library.Progress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Mark as Watched / Unwatched, for movies and whole series. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class WatchedTest {
    private val film = Item(1, "movie", "Film", "2020", "", null, null, 0.0, emptyList(), emptyList())
    private val show = Item(2, "tv", "Star: Trek", "2020", "", null, null, 0.0, emptyList(), emptyList())
    @Before fun start() { Library.init(RuntimeEnvironment.getApplication()); Library.clearWatched() }

    @Test fun movie() {
        Library.saveProgress("tt1", Progress(600, 6000, 600, 1, false)); Library.touchHistory(film, "tt1")
        Library.markWatched("tt1", false, null, true)
        assertTrue(Library.isWatched("tt1", false, null)); assertEquals(0, Library.resumeAt("tt1"))
        Library.markWatched("tt1", false, null, false)
        assertFalse(Library.isWatched("tt1", false, null)); assertNull(Library.progressOf("tt1")); assertTrue(Library.history().isEmpty())
    }

    @Test fun series() {
        val k = "Star: Trek" // a show without an IMDb id is kept under its title, colons and all
        Library.saveProgress("$k:1:2", Progress(600, 3000, 600, 1, false)); Library.saveProgress("tt12:1:1", Progress(5, 9, 5, 1, false))
        Library.saveLastEpisode(k, LastEp(1, 2, "Two", null, 45)); Library.touchHistory(show, k)
        Library.markWatched(k, true, 3 to 4, true)
        assertTrue(Library.isWatched(k, true, 3 to 4))
        for ((s, e) in listOf(1 to 2, 2 to 99, 3 to 4)) assertTrue("$s:$e", Library.progressOf("$k:$s:$e")!!.done)
        for ((s, e) in listOf(3 to 5, 4 to 1, 0 to 1)) assertNull("$s:$e", Library.progressOf("$k:$s:$e"))
        assertTrue(Library.lastEpisode(k)!!.done)
        assertFalse("a new episode aired", Library.isWatched(k, true, 3 to 5))
        // watching one of them again keeps its own place
        Library.saveProgress("$k:2:1", Progress(700, 3000, 700, 2, false)); assertEquals(700, Library.resumeAt("$k:2:1"))
        Library.markWatched(k, true, 3 to 4, false)
        assertNull(Library.progressOf("$k:1:1")); assertNull(Library.progressOf("$k:2:1")); assertNull(Library.lastEpisode(k)); assertTrue(Library.history().isEmpty())
        assertEquals(5, Library.progressOf("tt12:1:1")!!.pos) // other shows are left alone
    }
}
