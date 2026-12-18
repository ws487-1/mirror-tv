package im.wills.mirror

import im.wills.mirror.data.Endless
import im.wills.mirror.data.Item
import im.wills.mirror.data.RowPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import android.os.Looper
import org.robolectric.annotation.Config

/** The endless lists (round 15): pages keep coming, empty (fully filtered) pages are skipped, duplicates dropped, page 500 is the end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EndlessTest {
    private fun item(id: Int) = Item(id, "movie", "T$id", "2020", "", "/p.jpg", "/b.jpg", 0.0, emptyList(), emptyList())
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun keepsLoadingSkipsEmptyPagesAndDuplicates() {
        val asked = ArrayList<Int>()
        val e = Endless({ p ->
            asked += p
            // pages 3 and 4 are emptied by filters; page 5 repeats a title from page 2
            val ids = when (p) { 3, 4 -> emptyList(); 5 -> listOf(21, 50, 51); else -> (p * 10 until p * 10 + 3).toList() }
            RowPage(ids.map(::item), p, 7)
        })
        e.more(); idle()
        assertEquals(3, e.items.size)
        e.more(); idle() // page 2
        e.more(); idle() // pages 3, 4 empty -> skipped, page 5 has 2 new
        assertEquals(listOf(1, 2, 3, 4, 5), asked)
        assertEquals(listOf(10, 11, 12, 20, 21, 22, 50, 51), e.items.map { it.id })
        e.more(); idle(); e.more(); idle()
        assertTrue("ends at TMDB's last page", e.done)
        e.more(); idle()
        assertEquals(7, asked.size)
    }

    @Test fun nearOnlyLoadsCloseToTheEnd() {
        var calls = 0
        val e = Endless({ p -> calls++; RowPage((p * 100 until p * 100 + 20).map(::item), p, 900) }, (0 until 20).map(::item), 1)
        e.near(2, 15); idle()
        assertEquals(0, calls)
        e.near(6, 15); idle()
        assertEquals(1, calls)
        assertEquals(40, e.items.size)
    }

    @Test fun stopsAtPage500() {
        val e = Endless({ p -> RowPage(listOf(item(p)), p, 1001) }, emptyList(), 499)
        e.more(); idle()
        assertTrue(e.done)
        assertEquals(1, e.items.size)
    }
}
