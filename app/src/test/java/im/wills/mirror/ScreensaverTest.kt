package im.wills.mirror

import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import im.wills.mirror.ui.Screensaver
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** The screensaver counts idle time only while Mirror is on screen: coming back to Mirror never opens on it (Will, v43). */
class ScreensaverTest : ShotBase() {
    private fun idle(min: Long) { SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + min * 60_000); repeat(400) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); rule.mainClock.advanceTimeBy(16) } }

    @Test fun onlyWhileOnScreen() {
        rule.mainClock.autoAdvance = false
        val s = rule.activityRule.scenario
        idle(1); check(!Screensaver.active.value) { "too early" }
        s.moveToState(Lifecycle.State.CREATED)
        idle(30); check(!Screensaver.active.value) { "started behind another app" }
        s.moveToState(Lifecycle.State.RESUMED)
        idle(1); check(!Screensaver.active.value) { "up on return" }
        idle(6); check(Screensaver.active.value) { "never starts" }
        s.moveToState(Lifecycle.State.CREATED); s.moveToState(Lifecycle.State.RESUMED)
        check(!Screensaver.active.value) { "still up on return" }
        // from zero on every return, not on from where it was: 4 + 4 minutes is not 5
        idle(4); s.moveToState(Lifecycle.State.CREATED); s.moveToState(Lifecycle.State.RESUMED)
        idle(4); check(!Screensaver.active.value) { "went on counting after another app" }
        s.moveToState(Lifecycle.State.STARTED); s.moveToState(Lifecycle.State.RESUMED)
        idle(4); check(!Screensaver.active.value) { "went on counting after a panel over Mirror" }
    }
}
