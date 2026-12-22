package im.wills.mirror

import im.wills.mirror.data.AddonServer
import im.wills.mirror.data.Addons
import im.wills.mirror.data.RemoteAddons
import im.wills.mirror.ui.Screen
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.net.URLEncoder

/** Settings > Addons with a remote list, set up through the phone page as a person would. Made-up addons only. */
class AddonsShot : ShotBase() {
    @Test fun remoteList() {
        org.junit.Assume.assumeTrue(System.getenv("MIRROR_SHOTS") == "1")
        val web = ServerSocket(0); val at = "http://127.0.0.1:${web.localPort}"
        Thread {
            while (!web.isClosed) runCatching {
                web.accept().use { c ->
                    val r = c.getInputStream().bufferedReader(); val path = r.readLine().split(" ")[1]
                    while (r.readLine().isNotEmpty()) Unit
                    val b = (if (path == "/list") "$at/One/manifest.json\n$at/Two/manifest.json" else """{"name":"Sample ${path.split("/")[1]}","types":["movie"],"resources":["stream"]}""").toByteArray()
                    c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray() + b)
                }
            }
        }.apply { isDaemon = true }.start()
        rule.mainClock.autoAdvance = false
        pause(4000); ui { im.wills.mirror.update.Updater.later() }
        AddonServer.start("127.0.0.1"); go(Screen.Addons, 1500); shot("a01-addons-empty")
        val page = "http://127.0.0.1:" + checkNotNull(AddonServer.address).substringAfterLast(":")
        fun phone(path: String, form: String?, save: String): String {
            var out: String? = null
            Thread {
                out = runCatching {
                    val c = URL(page + path).openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection
                    if (form != null) { c.requestMethod = "POST"; c.doOutput = true; c.outputStream.write(form.toByteArray()) }
                    c.inputStream.bufferedReader().readText()
                }.getOrElse { "failed: $it" }
            }.start()
            while (out == null) pause(50)
            File(File(System.getProperty("tourDir") ?: "build/tour"), "$save.html").writeText(out!!)
            return out!!
        }
        fun url(u: String) = "url=" + URLEncoder.encode(u, "UTF-8")
        phone("/", null, "p1-before")
        phone("/add", url("$at/Mine/manifest.json"), "p2-added")
        val p = phone("/follow", url("$at/list"), "p3-following")
        check("Following your list: 2 addons" in p && "/list" !in p && at !in p) { p }
        pause(600); shot("a02-addons-following")
        check(Addons.list.map { it.name } == listOf("Sample One", "Sample Two", "Sample Mine")) { Addons.list.map { it.name } }
        ui { nav.pop() }; pause(1500); go(Screen.Settings, 1500); key(android.view.KeyEvent.KEYCODE_DPAD_DOWN, 6); key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT); key(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        pause(600); shot("a03-settings"); ok(); pause(1500); shot("a04-settings-checked")
        check(RemoteAddons.status.value == "2 addons") { RemoteAddons.status.value }
        AddonServer.start("127.0.0.1"); go(Screen.Addons, 800); check("Stopped" in phone("/unfollow", "", "p4-stopped")); check(Addons.list.map { it.name } == listOf("Sample Mine"))
        println("TOUR addons done"); web.close()
    }
}
