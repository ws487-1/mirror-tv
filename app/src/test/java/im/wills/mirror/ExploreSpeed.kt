package im.wills.mirror

import im.wills.mirror.ui.Key
import im.wills.mirror.ui.Screen
import org.junit.Test

/** Racing through Explore's lists (Will, v42). Live TMDB data; run as HomeShot. Prints how long steps take on this machine. */
class ExploreSpeed : ShotBase() {
    private fun frame(ms: Long = 16) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)); rule.mainClock.advanceTimeBy(ms) }

    @Test fun race() {
        org.junit.Assume.assumeTrue(System.getenv("MIRROR_SHOTS") == "1")
        rule.mainClock.autoAdvance = false
        pause(9000)
        ui { im.wills.mirror.update.Updater.later() }
        go(Screen.Browse("explore"), 12000); shot("x01-genres")
        // held down: a step every 50 ms, as fast as the remote repeats
        fun run(k: Key, n: Int): String {
            val cost = ArrayList<Long>()
            repeat(n) {
                val t = System.nanoTime()
                ui { nav.key(k) }; frame(); cost += System.nanoTime() - t
                frame(); frame(18)
            }
            cost.sort()
            return "median ${cost[n / 2] / 1000} us, worst ${cost.last() / 1000} us"
        }
        println("SPEED genres down " + run(Key.Down, 12)); shot("x02-running")
        println("SPEED genres down " + run(Key.Down, 5)); println("SPEED genres up " + run(Key.Up, 16))
        pause(150); shot("x03-just-stopped"); pause(2500); shot("x04-settled")
        ui { nav.key(Key.Right) }; pause(1500)
        println("SPEED subs down " + run(Key.Down, 30)); shot("x05-subs-running"); pause(400); shot("x06-subs-stopped"); pause(3000); shot("x07-subs-settled")
        println("SPEED subs up " + run(Key.Up, 10)); ui { nav.key(Key.Right) }; pause(1500); shot("x08-grid")
        down(3); shot("x09-grid-page2")
        println("TOUR race ok")
    }
}
