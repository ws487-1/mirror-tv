package im.wills.mirror

import im.wills.mirror.data.Settings
import im.wills.mirror.ui.Key
import im.wills.mirror.ui.Screen
import org.junit.Test

/** Sides switched (Settings > Developer): the large buttons on Home, and how they grow and shrink on the way to other pages. Live TMDB data; run as HomeShot. */
class SwitchedShot : ShotBase() {
    private val side get() = nav.side
    private fun press(k: Key) = ui { nav.key(k) }
    private fun state(big: Boolean, open: Boolean, shown: Float, grow: Float) =
        check(side.big == big && side.open == open && kotlin.math.abs(side.shown - shown) < .01f && kotlin.math.abs(side.grow.value - grow) < .01f) { "big=${side.big} open=${side.open} shown=${side.shown} grow=${side.grow.value} top=${nav.top.screen}" }

    @Test fun switched() {
        org.junit.Assume.assumeTrue(System.getenv("MIRROR_SHOTS") == "1")
        rule.mainClock.autoAdvance = false
        ui { Settings.sidesSwitched.value = true }
        pause(2500); seed(); pause(8000)
        ui { im.wills.mirror.update.Updater.later(); Settings.trailerHome.value = -1 }; pause(3000)
        state(true, false, 1f, 1f); shot("w01-home")
        // the posters, then into the buttons and back
        right(); left(); pause(300); left(); pause(800); state(true, true, 1f, 1f); shot("w02-buttons")
        right(); pause(500); state(true, false, 1f, 1f)
        back(); check(side.open); ui { check(!nav.key(Key.Back)) }
        // down to Explore: they shrink, once; up again: they grow
        press(Key.Down); pause(170); shot("w03-shrinking"); pause(110); shot("w04-shrinking"); pause(2500); state(false, true, 1f, 0f); shot("w05-explore")
        press(Key.Up); pause(130); shot("w06-growing"); pause(100); shot("w07-growing"); pause(1500); state(true, true, 1f, 1f); shot("w08-home")
        down(4); pause(1500); state(false, true, 1f, 0f); shot("w09-settings"); up(3); pause(1500)
        // into Explore, and Back
        right(); pause(900); state(false, false, 0f, 0f); check(nav.top.screen == Screen.Browse("explore")); shot("w10-explore")
        press(Key.Back); pause(150); shot("w11-back"); pause(900); state(true, false, 1f, 1f)
        // the rows: the buttons leave, the normal menu is there on Left
        press(Key.Down); pause(150); shot("w12-rows-opening"); pause(4000); state(false, false, 0f, 1f); shot("w13-rows")
        left(); pause(900); state(false, true, 1f, 0f); shot("w14-rows-menu")
        // Home again from another page is always its main screen
        down(); pause(1500); up(); pause(1500); state(true, true, 1f, 1f); shot("w15-home-again")
        right(); pause(500); down(); pause(1500); up(); pause(1200); state(true, false, 1f, 1f); shot("w16-rows-closed")
        // a title's page grows out of the art; rows stay open behind one
        ok(); pause(50)
        ui { nav.top.let { } }; if (nav.top.screen == Screen.Home) pause(3000)
        val d = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", 95396) }
        while (nav.stack.size > 1) { back(); pause(700) }
        ui { nav.open(d.item, nav.top.cardSnap!!()) }; pause(200); shot("w17-details-opening"); pause(4000); state(false, false, 0f, 1f); shot("w18-details")
        left(); pause(900); state(false, true, 1f, 0f); check(nav.top.screen is Screen.Details); right(); pause(700)
        press(Key.Back); pause(650); shot("w19-details-closing"); pause(1500); state(true, false, 1f, 1f); shot("w20-home")
        down(); pause(900); ui { nav.open(d.item, nav.top.cardSnap!!()) }; pause(3000); back(); pause(1500); state(false, false, 0f, 1f); shot("w21-rows-again")
        left(); down(); up(); pause(1500); check(side.big); right(); pause(900); state(true, false, 1f, 1f)
        // the icons off
        ui { Settings.menuIcons.value = false }; down(); pause(900); shot("w22-no-icons"); up(); pause(900)
        println("TOUR switched ok")
    }

    /** The switch, flipped where it lives; then what a step between Home and Explore costs per frame, with it off and on. */
    @Test fun toggleAndSpeed() {
        org.junit.Assume.assumeTrue(System.getenv("MIRROR_SHOTS") == "1")
        rule.mainClock.autoAdvance = false
        pause(2500); seed(); pause(8000)
        ui { im.wills.mirror.update.Updater.later(); Settings.trailerHome.value = -1 }; pause(9000)
        fun frame(ms: Long = 16) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)); rule.mainClock.advanceTimeBy(ms) }
        fun run(name: String, k: Key) {
            val d = ArrayList<Long>()
            repeat(4) { repeat(36) { f -> val t = System.nanoTime(); if (f == 0) press(if (it % 2 == 0) k else if (k == Key.Down) Key.Up else k); frame(); d += System.nanoTime() - t }; pause(600) }
            d.sort(); println("SPEED %-10s median %d us, p95 %d, worst %d".format(name, d[d.size / 2] / 1000, d[d.size * 95 / 100] / 1000, d.last() / 1000))
        }
        for (round in 0..1) for (on in listOf(false, true)) {
            go(Screen.Settings, 1500); ui { Settings.sidesSwitched.value = on; Settings.originalHome.value = false }; pause(1500); back(); pause(4000)
            shot("x-$round-${if (on) "on" else "off"}")
            check(side.switched == on && side.big == on)
            left(); pause(900); check(side.open)
            run(if (on) "switched" else "v43", Key.Down)
            right(); pause(900); check(!side.open && nav.top.screen == Screen.Home)
            down(); pause(1500); check(side.homeRows()); up(); pause(1200)
        }
        println("TOUR toggle ok")
    }
}
