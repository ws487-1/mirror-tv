package im.wills.mirror

import im.wills.mirror.ui.Screen
import org.junit.Test

/**
 * The side menu on every page (v40): opening with Left and Back, resting on a button to see its page, entering,
 * cancelling, deep pages; and More like this. Live TMDB data. Run as HomeShot.
 */
class SideMenuShot : ShotBase() {
    private fun start() {
        org.junit.Assume.assumeTrue(System.getenv("MIRROR_SHOTS") == "1")
        rule.mainClock.autoAdvance = false
        pause(2500)
        seed()
        pause(8000)
        ui {
            im.wills.mirror.update.Updater.later()
            im.wills.mirror.data.Settings.run { listOf(trailerHome, trailerDetails, trailerExplore, trailerMore).forEach { it.value = -1 } }
        }
        pause(2500)
    }
    private val side get() = nav.side
    private fun top(s: Screen, size: Int) = check(nav.top.screen == s && nav.stack.size == size && nav.stack.none { it in side.extra } && side.extra.map { it.screen }.distinct().size == side.extra.size && side.peek == null) { "${nav.stack.map { it.screen }} extra=${side.extra.map { it.screen }} peek=${side.peek?.screen}" }

    @Test fun menu() {
        start()
        shot("s01-home")
        // every section's page is built before the menu is ever opened
        pause(9000); check(side.extra.size == 4) { "ready: ${side.extra.map { it.screen }}" }
        right(2); left(2); check(!side.open)
        ui { nav.key(im.wills.mirror.ui.Key.Left) }; pause(110); shot("s02-sliding"); pause(1500)
        check(side.open); shot("s03-open")
        // resting on a button brings its page up; skimming doesn't build the ones passed
        down(); pause(3500); shot("s04-explore"); check(nav.stack.size == 1 && side.peek?.screen == Screen.Browse("explore"))
        down(); pause(2500); shot("s05-search")
        down(); pause(2500); shot("s06-library")
        down(); pause(2000); shot("s07-settings")
        up(); pause(800); right(); pause(1500); check(!side.open); top(Screen.Browse("saved"), 2); shot("s08-library-entered")
        // a held Left runs along the row but never opens the menu
        right(3); repeat(6) { ui { nav.held = true; nav.key(im.wills.mirror.ui.Key.Left); nav.held = false }; pause(100) }; check(!side.open)
        left(); check(side.open && side.sel == 3)
        // Back untouched closes it; on another button it lands on that page (v42)
        back(); check(!side.open); top(Screen.Browse("saved"), 2)
        left(); up(); pause(800); back(); check(!side.open); top(Screen.Search, 2)
        back(); pause(600); top(Screen.Home, 1); check(!side.open)
        // Home: Back opens it, wherever you are in the rows
        down(2); pause(1500); shot("s09-rows"); back(); pause(900); check(side.open); shot("s10-rows-open")
        // quick choice, before the page has been shown
        ui { nav.key(im.wills.mirror.ui.Key.Down); nav.key(im.wills.mirror.ui.Key.Ok) }; pause(60); shot("s11-quick-choice"); pause(1500)
        top(Screen.Browse("explore"), 2)
        left(); up(); pause(900); ok(); pause(900); top(Screen.Home, 1); check(!side.open)
        // Back twice on Home leaves (key() answers false)
        back(); pause(600); check(side.open); ui { check(!nav.key(im.wills.mirror.ui.Key.Back)) }; left(); right(); pause(600); check(!side.open)
        println("TOUR menu ok")
    }

    @Test fun deep() {
        start()
        val d = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", 95396) }
        ui { nav.open(d.item, null) }; pause(5000)
        left(); pause(1000); check(side.open && side.sel == 0); shot("s20-details")
        right(); pause(700); check(nav.top.screen is Screen.Details)
        left(); down(2); pause(1500); up(2); pause(1000); shot("s21-details-home"); back(); pause(900); top(Screen.Home, 1); ui { nav.open(d.item, null) }; pause(3000); left(); back(); check(nav.top.screen is Screen.Details && nav.stack.size == 2)
        down(4); pause(1500); shot("s22-cast"); left(); pause(900); check(side.open); shot("s23-cast-menu"); back()
        ui { nav.key(im.wills.mirror.ui.Key.Right) }; pause(300)
        down(); pause(5000); shot("s24-more")
        right(2); pause(2500); shot("s25-more-moved")
        ui { nav.key(im.wills.mirror.ui.Key.Ok) }; repeat(80) { if (nav.fly == null) pause(16) }; check(nav.fly != null)
        pause(90); shot("s26-more-fly"); pause(4500); check(nav.stack.size == 3); shot("s27-more-details")
        back(); check(nav.stack.size <= 3); pause(2000); check(nav.stack.size == 2); shot("s28-more-back")
        left(2); left(); pause(900); check(side.open); shot("s29-more-menu")
        // OK on the untouched button goes to that section itself
        ok(); pause(1200); top(Screen.Home, 1)
        go(Screen.Episodes(d.item), 5000); left(); pause(900); check(side.open); shot("s30-episodes"); back()
        back(); pause(500)
        go(Screen.Person(6193, null), 6000); left(); pause(900); check(side.open); shot("s31-person"); down(4); pause(900); right(); pause(900); top(Screen.Settings, 2)
        // the original Home, from Settings > Developer: its own menu, and no side menu anywhere
        ui { im.wills.mirror.data.Settings.originalHome.value = true }; pause(500); left(); check(!side.open)
        back(); pause(3000); shot("s32-original-home"); left(); pause(1500); down(); pause(3000); shot("s33-original-rows")
        println("TOUR deep ok")
    }
}
