package im.wills.mirror

import im.wills.mirror.ui.Screen
import org.junit.Test

/** The quick actions pop-up (hold OK), and Home's open rows. Run as HomeShot. */
class QuickShot : ShotBase() {
    private fun hold(gap: Long = 1500) { ui { nav.key(im.wills.mirror.ui.Key.LongOk) }; pause(gap) }

    /** Posters of a row that are decoded in memory right now, at the size the row draws them. */
    private fun ready(items: List<im.wills.mirror.data.Item>, w: Float, h: Float): Int {
        val k = im.wills.mirror.ui.Canvas.pxPerUnit
        val keys = coil3.SingletonImageLoader.get(rule.activity).memoryCache!!.keys.map { it.key }
        return items.count { i -> im.wills.mirror.data.img(i.poster)?.let { u -> val f = im.wills.mirror.ui.Images.sized(u, (w * k).toInt()); keys.any { it == f } } == true }
    }

    /** v39: the pop-up on every page with posters, the larger menu, opening and closing Details from the open rows. */
    @Test fun quick() {
        org.junit.Assume.assumeTrue(System.getenv("MIRROR_SHOTS") == "1")
        val lib = im.wills.mirror.data.Library
        rule.mainClock.autoAdvance = false
        pause(2500)
        seed()
        pause(9000)
        ui { im.wills.mirror.update.Updater.later(); listOf(im.wills.mirror.data.Settings.trailerHome, im.wills.mirror.data.Settings.trailerDetails, im.wills.mirror.data.Settings.trailerExplore, im.wills.mirror.data.Settings.trailerMore).forEach { it.value = -1 } }
        pause(3000)
        // the rows below have never been on screen yet
        im.wills.mirror.ui.HomeExtData.peek()!!.filter { it.id != "cw" && it.id != "up" }.forEach { r ->
            println("TOUR preload ${r.id}: ${ready(r.cards.take(8).map { it.item }, 196f, 294f)} of ${r.cards.take(8).size} posters in memory before the row was opened")
        }
        left(); pause(1500); hold(); shot("q01-cw-at-rest")
        back(); pause(500); check(nav.menu == null && nav.top.screen is Screen.Home)
        down(); pause(2500); shot("q02-open")
        right(7); pause(1500); hold(); shot("q03-open-menu")
        val at = nav.menu!!.target.item
        // add to Library, then watched
        while (nav.menu!!.labels[nav.menu!!.sel] !in listOf("Add to Library", "Remove from Library")) down()
        val was = lib.isSaved(at.type, at.id)
        ok(); shot("q04-said"); check(lib.isSaved(at.type, at.id) != was); pause(1200); check(nav.menu == null)
        hold()
        while (!nav.menu!!.labels[nav.menu!!.sel].startsWith("Mark as")) down()
        ok(); pause(1200)
        // (it leaves Up next once it's watched, so ask the store rather than the card)
        kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details(at.type, at.id) }.let { check(lib.isWatched(it.imdbId!!, at.type == "tv", it.lastAired)) }
        // View Details: grows out of the small art and shrinks back into it
        hold(); ui { nav.key(im.wills.mirror.ui.Key.Ok) }
        repeat(60) { if (nav.fly == null) pause(16) }
        check(nav.fly != null); pause(60); shot("q05-fly"); pause(5000)
        check(nav.top.screen is Screen.Details); shot("q06-details")
        back(); pause(250); shot("q07-fly-back"); pause(2500); check(nav.top.screen is Screen.Home); shot("q08-back-open")
        // Episodes from a series, and back to the same poster
        val tv = 95396; ui { nav.push(Screen.Browse("saved")) }; pause(4000)
        right(1); pause(1200); hold(); shot("q09-library")
        check("Episodes" in nav.menu!!.labels)
        while (nav.menu!!.labels[nav.menu!!.sel] != "Episodes") down(); ok(); pause(4000); check(nav.top.screen is Screen.Episodes); shot("q10-episodes"); back(); pause(1500); check(nav.top.screen is Screen.Browse)
        // a series marked as a whole
        val d = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", tv) }; val show = d.imdbId!!
        ui { lib.markWatched(show, true, d.lastAired, true) }; pause(300)
        check(lib.progressOf("$show:1:3")?.done == true && lib.savedProgress("$show:1:3") == null && lib.isWatched(show, true, d.lastAired))
        ui { nav.open(d.item, null) }; pause(4000); shot("q11-series-watched")
        ui { nav.push(Screen.Episodes(d.item)) }; pause(4000); shot("q12-episodes-watched"); back(); pause(800)
        ui { lib.markWatched(show, true, d.lastAired, false) }; check(lib.progressOf("$show:1:3") == null && lib.lastEpisode(show) == null)
        down(4); pause(1200); down(); pause(3000); if (nav.top.screen is Screen.Details) { down(); pause(3000); hold(); shot("q13-more") ; if (nav.menu != null) back() }
        back(); pause(1500)
        go(Screen.Browse("explore"), 6000); right(); pause(500); right(); pause(3000); right(4); pause(1500); hold(); shot("q14-explore"); back()
        go(Screen.Search, 5000); down(3); pause(2000); hold(); shot("q15-search"); if (nav.menu != null) back()
        go(Screen.Person(6193, null), 7000); right(3); pause(1500); hold(); shot("q16-person"); if (nav.menu != null) back()
        // Play Trailer opens the full screen trailer page
        hold(); val m = nav.menu!!; val i = m.labels.indexOf("Play Trailer"); if (i >= 0) { down(i - m.sel)
            // (left again before the page builds its player, which Robolectric can only do on the wrong thread)
            ui { nav.key(im.wills.mirror.ui.Key.Ok); check(nav.top.screen is Screen.TrailerFull && nav.menu == null); nav.pop() }; pause(1200); check(nav.top.screen !is Screen.TrailerFull) }
        println("TOUR quick done")
    }
}
