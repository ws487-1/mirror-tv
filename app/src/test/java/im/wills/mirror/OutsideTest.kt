package im.wills.mirror

import im.wills.mirror.ui.PlayerHooks
import im.wills.mirror.ui.Screen
import im.wills.mirror.ui.SourcesArgs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/** What something outside Mirror can read (ui/Outside.kt): every page names its items, and says which one is highlighted. */
class OutsideTest : ShotBase() {
    private fun pic(name: String) { if (System.getenv("MIRROR_SHOTS") != null) shot(name) }
    private fun items(): List<JSONObject> {
        val w = java.io.StringWriter()
        ui { rule.activity.dump("", null, java.io.PrintWriter(w, true), arrayOf("screen")) }
        val a = JSONArray(w.toString().lines().single { it.startsWith("SCREEN ") }.removePrefix("SCREEN "))
        return (0 until a.length()).map { a.getJSONObject(it) }
    }
    private fun JSONObject.text() = getString("text")
    private fun list(n: List<JSONObject> = items()) = n.joinToString("\n") { it.toString() }
    /** The one highlighted item; the page is printed, for reading through. */
    private fun at(page: String): String {
        val l = items(); println("OUTSIDE $page\n" + list(l))
        val on = l.filter { it.optBoolean("focused") }
        check(on.size == 1) { "$page: ${on.size} highlighted\n${list(l)}" }
        check(on[0].getBoolean("focus"))
        return on[0].text()
    }
    private fun has(vararg t: String) = t.forEach { w -> check(items().any { it.text() == w }) { "no \"$w\"\n${list()}" } }
    private fun hasNot(vararg t: String) = t.forEach { w -> check(items().none { it.text() == w }) { "\"$w\" shouldn't be there\n${list()}" } }

    /** A test build always finds a newer one, when it can ask: its question comes now, not in the middle. */
    private fun offered() { val end = System.currentTimeMillis() + 15_000; while (im.wills.mirror.update.Updater.offer.value == null && System.currentTimeMillis() < end) pause(200); pause(400) }
    /** What Android itself has marked as focused, asked of the view as uiautomator would. */
    private fun android(): List<String> {
        val out = ArrayList<String>()
        fun find(v: android.view.View): android.view.View? = if (v is androidx.compose.ui.node.RootForTest) v else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        ui {
            val v = find(rule.activity.window.decorView)!!; val p = v.accessibilityNodeProvider
            fun walk(id: Int) {
                val n = p.createAccessibilityNodeInfo(id) ?: return
                if (n.isFocused && n.isVisibleToUser) out += n.contentDescription.toString()
                val kids = android.view.accessibility.AccessibilityNodeInfo::class.java.getMethod("getChildNodeIds").invoke(n)
                    .let { a -> a?.let { l -> (0 until (l.javaClass.getMethod("size").invoke(l) as Int)).map { i -> l.javaClass.getMethod("get", Int::class.java).invoke(l, i) as Long } } ?: emptyList() }
                kids.forEach { walk((it shr 32).toInt()) }
            }
            walk(-1)
        }
        return out
    }

    @Test fun pages() {
        rule.mainClock.autoAdvance = false
        println("OUTSIDE greeting\n" + list()); check(items().none { it.optBoolean("focus") }) { list() }
        seed(); ui { im.wills.mirror.ui.Greeting.phase.value = im.wills.mirror.ui.GreetPhase.Done }; pause(6000); offered()
        // the update question covers everything
        if (im.wills.mirror.update.Updater.offer.value != null) { check("nstall" in at("update")); right(); check(at("update, right") == "Later"); ok(); pause(800) }
        val a = at("home"); right(); val b = at("home, right"); check(a != b); left(); check(at("home, back left") == a)
        down(); pause(800); at("home, second row"); up(); pause(800)

        left(); pause(700); check(at("menu") == "Home"); has("Explore", "Search", "Library", "Settings")
        down(); pause(900); check(at("menu, on Explore") == "Explore"); key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT); pause(4000); hasNot("Library")
        val g = at("explore"); down(2); pause(3000); check(at("explore, two down") != g)
        right(); pause(500); at("explore, sub-genres"); right(); pause(3000); at("explore, posters"); down(4); pause(900); at("explore, next page")

        go(Screen.Browse("saved"), 4000); val l = at("library"); check("(" in l); right(); check(at("library, right") != l); right(8); pause(900); at("library, next page"); left(8); up(3); check(at("library, tabs") == "All"); hasNot(g)
        go(Screen.Search, 4000); check(at("search") == "a"); right(2); check(at("search, two right") == "c")
        go(Screen.Settings, 2000); check(at("settings") == "Appearance"); right(); check(at("settings, rows") == "Greeting")
        check(items().first { it.text() == "Greeting" }.getBoolean("checked")); pic("outside-settings")

        val d = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", 95396) }
        go(Screen.Details(d.item), 5000); check(at("details") == "Resume"); has("Trailer", "Episodes", "In Library", "Severance"); hasNot("Appearance"); pic("outside-details")
        down(4); pause(1500); val who = at("details, cast"); hasNot("Resume"); right(6); pause(900); check(at("details, more cast") != who); hasNot(who); down(); pause(1500); at("details, more like this")
        go(Screen.Episodes(d.item), 5000); val e = at("episodes"); check(e.startsWith("Episode ")); down(); pause(900); check(at("episodes, down") != e)
        check(items().count { it.optBoolean("selected") } == 1); pic("outside-episodes")
        // Android's reader, without asking Mirror first: up to date by itself once a slide has settled
        val am = org.robolectric.Shadows.shadowOf(rule.activity.getSystemService(android.view.accessibility.AccessibilityManager::class.java))
        am.setEnabled(true); down(2); pause(1200); val byAndroid = android(); am.setEnabled(false)
        check(byAndroid.size == 1 && byAndroid[0] == at("episodes, three down")) { byAndroid }
        go(Screen.Person(d.cast.first().id, null), 5000); at("person")
        ui { nav.home() }; pause(1500)

        // the quick menu, then the update question, each over the page
        val home = at("home again")
        ui { nav.key(im.wills.mirror.ui.Key.LongOk) }; pause(3000); check(at("quick menu") != home); hasNot(home); pic("outside-quick"); back(); check(at("quick menu closed") == home)
        ui { im.wills.mirror.ui.Screensaver.active.value = true }; pause(300); check(items().none { it.optBoolean("focus") }) { list() }
        ui { im.wills.mirror.ui.Screensaver.active.value = false }; pause(1000); check(at("awake") == home)
    }

    @Test fun playing() {
        rule.mainClock.autoAdvance = false
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            val body = """{"streams":[${listOf("a", "b", "c").joinToString(",") { """{"name":"Fake 1080p","title":"Source $it 2 GB","url":"https://example.invalid/$it.mkv?key=secret"}""" }}]}""".toByteArray()
            x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) }
        }
        server.start()
        ui { im.wills.mirror.data.Addons.list.clear(); im.wills.mirror.data.Addons.list += im.wills.mirror.data.Addon("http://127.0.0.1:${server.address.port}/manifest.json", "Fake", emptyList(), true, null)
            im.wills.mirror.data.Settings.skipSegments.value = "off"; im.wills.mirror.ui.Greeting.phase.value = im.wills.mirror.ui.GreetPhase.Done }
        pause(1000); offered(); if (im.wills.mirror.update.Updater.offer.value != null) back()
        val fake = FakeEngine(); PlayerHooks.engine = { _, _ -> fake }
        val d = kotlinx.coroutines.runBlocking { im.wills.mirror.data.Tmdb.details("tv", 95396) }
        go(Screen.Sources(SourcesArgs(null, "Severance", "S1 E1 · Good News About Hell", 57, null, null, "tv", d.imdbId, 1, 1, item = d.item, manual = true)), 3000)
        val s = at("sources"); check("Source a" in s && "secret" !in list() && "example" !in list()); down(); check("Source b" in at("sources, down")); up(2); at("sources, addons"); down(); ok(); pause(1000)
        ui { fake.onFirstFrame() }; pause(8000)
        println("OUTSIDE playing\n" + list()); check(items().none { it.optBoolean("focus") }) { list() }
        down(); pause(600); val first = at("player controls"); pic("outside-player")
        right(); check(at("player, right") != first); up(); check(at("player, bar").startsWith("Position ")); down()
        // every button along the row, each opened where it opens something over the picture
        val seen = LinkedHashSet<String>()
        while (true) { val b = at("button"); if (!seen.add(b)) break; right() }
        println("OUTSIDE buttons $seen"); check("Episodes" in seen && "Subtitles" in seen) { seen }
        for (w in listOf("Subtitles", "Episodes")) {
            key(android.view.KeyEvent.KEYCODE_DPAD_LEFT, 12); while (items().first { it.optBoolean("focused") }.text() != w) right()
            ok(); pause(2500); at("$w open"); hasNot(first); pic("outside-player-$w"); down(); at("$w, down"); back(); pause(600); if (items().none { it.optBoolean("focused") }) { down(); pause(500) }
        }
        server.stop(0)
    }
}
