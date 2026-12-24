package im.wills.mirror

import im.wills.mirror.data.Settings
import im.wills.mirror.ui.Key
import org.junit.Test

/** What each key press costs the UI thread, frame by frame, on the original Home and the new one. Live TMDB data; run as HomeShot. */
class HomeSpeed : ShotBase() {
    private fun frame(ms: Long = 16) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)); rule.mainClock.advanceTimeBy(ms) }

    @Test fun compare() {
        org.junit.Assume.assumeTrue(System.getenv("MIRROR_SHOTS") == "1")
        rule.mainClock.autoAdvance = false
        pause(6000)
        ui { im.wills.mirror.update.Updater.later() }
        seed(); ui { Settings.trailerHome.value = -1 }; pause(6000)

        /** Presses [k] [n] times, [frames] frames apart: the key with its first frame, the frames after it, and the worst frame of all. */
        fun run(name: String, k: Key, n: Int, frames: Int) {
            val first = ArrayList<Long>(); val rest = ArrayList<Long>(); val total = ArrayList<Long>()
            repeat(n) {
                var sum = 0L
                repeat(frames) { f ->
                    val t = System.nanoTime()
                    if (f == 0) ui { nav.key(k) }
                    frame()
                    val d = System.nanoTime() - t
                    sum += d; if (f == 0) first += d else rest += d
                }
                total += sum
            }
            fun List<Long>.at(q: Double) = sorted().let { it[((it.size - 1) * q).toInt()] / 1000 }
            println("SPEED %-34s first %6d us (worst %6d)  later %5d (p95 %5d, worst %6d)  per press %6d".format(name, first.at(.5), first.at(1.0), rest.at(.5), rest.at(.95), rest.at(1.0), total.at(.5)))
        }
        fun walk(n: String, orig: Boolean) {
            Settings.originalHome.value.let { if (it != orig) ui { Settings.originalHome.value = orig } }
            pause(5000)
            if (orig) {
                run("$n menu down", Key.Down, 4, 14); pause(400); run("$n menu up", Key.Up, 4, 14); pause(400)
                run("$n menu fast down", Key.Down, 4, 6); run("$n menu fast up", Key.Up, 4, 6); pause(400)
                run("$n into the row", Key.Left, 1, 30); pause(1500)
            }
            run("$n row right", Key.Right, 3, 24); pause(1200); run("$n row left", Key.Left, 3, 24); pause(1200)
            run("$n rows open", Key.Down, 1, 40); pause(1500)
            run("$n next row", Key.Down, 2, 32); pause(1500)
            run("$n held right", Key.Right, 14, 6); pause(1500)
            run("$n rows up", Key.Up, 2, 32); pause(1000)
            run("$n rows close", Key.Up, 1, 40); pause(1500)
            if (orig) { run("$n back to the menu", Key.Up, 1, 20); pause(500); ui { repeat(4) { nav.key(Key.Up) } }; pause(500) }
        }
        repeat(2) { walk("new$it", false); walk("orig$it", true) }
        println("TOUR homespeed ok")
    }
}
