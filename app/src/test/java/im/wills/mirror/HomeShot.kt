package im.wills.mirror

import im.wills.mirror.ui.Screen
import org.junit.Test

/**
 * Home (Collapsing cinema): at rest, the first row, the rows opened, deeper rows, back up. Live TMDB data.
 * Run: MIRROR_SHOTS=1 ./gradlew :app:testDebugUnitTest --tests '*HomeShot*'  (pictures in app/build/tour)
 */
class HomeShot : ShotBase() {
    @Test fun home() {
        org.junit.Assume.assumeTrue(System.getenv("MIRROR_SHOTS") == "1")
        rule.mainClock.autoAdvance = false
        pause(2500)
        seed()
        pause(9000)
        ui { im.wills.mirror.update.Updater.later(); im.wills.mirror.data.Settings.trailerHome.value = -1 }; pause(800)
        shot("h01-rest-menu")
        down(); pause(1500); shot("h02-menu-explore")
        left(); pause(3500); shot("h03-first-row")
        right(2); pause(2500); shot("h04-first-row-moved")
        ui { nav.key(im.wills.mirror.ui.Key.Down) }; pause(60); shot("h05a"); pause(60); shot("h05b"); pause(80); shot("h05c")
        pause(5000); shot("h06-open")
        down(); pause(5000); shot("h07-open-row3")
        down(); pause(5000); shot("h08-open-row4")
        up(3); pause(4000); shot("h09-back-at-rest")
        up(); pause(2500); shot("h10-menu-again")
    }
}
