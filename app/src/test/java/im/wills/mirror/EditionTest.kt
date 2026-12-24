package im.wills.mirror

import im.wills.mirror.data.Library
import im.wills.mirror.ui.Greeting
import im.wills.mirror.update.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A fresh install of either edition (run again with -Pedition=public): its own greeting and update channel, no data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class EditionTest {
    @Test fun freshInstall() {
        val app = RuntimeEnvironment.getApplication()
        im.wills.mirror.data.Settings.init(app); Library.init(app)
        val public = app.packageName == "im.wills.mirror.pub"
        assertEquals(if (public) "Good evening." else "Good evening, Will.", Greeting.text(Library.name.value, 20))
        assertEquals("https://raw.githubusercontent.com/ws487-1/mirror-tv/main/updates/${if (public) "public/" else ""}version.json", Updater.VERSION_URL)
        assertEquals(!public, BuildConfig.SAMPLE_WATCH)
        assertEquals(!public, BuildConfig.SIDES_SWITCHED)
        assertTrue(Library.saved.isEmpty() && Library.recent.isEmpty() && Library.history().isEmpty())
        // clearing the name, or a full reset, goes back to the edition's own name
        Library.set(app, "name", "Sam"); assertEquals("Good evening, Sam.", Greeting.text(Library.name.value, 20))
        Library.resetAll(app)
        assertEquals(BuildConfig.DEFAULT_NAME, Library.name.value)
    }
}
