package im.wills.mirror.data

import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * A tiny web page served by the box on the local network while Settings > Addons is open. Open it on a phone or
 * computer on the same Wi-Fi, paste an addon's manifest URL, and it is saved on the box only. Nothing leaves the
 * home network and nothing is logged.
 */
object AddonServer {
    @Volatile private var server: ServerSocket? = null
    var address: String? = null
        private set

    /** [on]: the address to show, for tests on a machine without a home network. */
    fun start(on: String? = null): String? {
        if (server != null) return address
        val ip = on ?: localIp() ?: return null
        for (port in 8090..8099) {
            val s = runCatching { ServerSocket(port) }.getOrNull() ?: continue
            server = s
            address = "http://$ip:$port"
            Thread({ loop(s) }, "addon-page").apply { isDaemon = true }.start()
            return address
        }
        return null
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private fun localIp(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    private fun loop(s: ServerSocket) {
        while (!s.isClosed) {
            val c = runCatching { s.accept() }.getOrNull() ?: break
            Thread { runCatching { handle(c) }; runCatching { c.close() } }.start()
        }
    }

    private fun handle(c: Socket) {
        c.soTimeout = 15000
        val r = BufferedReader(InputStreamReader(c.getInputStream(), Charsets.UTF_8))
        val line = r.readLine() ?: return
        val parts = line.split(" ")
        val method = parts.getOrNull(0) ?: ""
        val path = parts.getOrNull(1) ?: "/"
        var len = 0
        while (true) {
            val h = r.readLine() ?: break
            if (h.isEmpty()) break
            if (h.startsWith("content-length:", ignoreCase = true)) len = h.substringAfter(":").trim().toIntOrNull() ?: 0
        }
        val body = if (method == "POST" && len > 0) CharArray(minOf(len, 16384)).let { buf -> var n = 0; while (n < buf.size) { val k = r.read(buf, n, buf.size - n); if (k < 0) break; n += k }; String(buf, 0, n) } else ""
        val form = body.split("&").mapNotNull { kv -> kv.split("=", limit = 2).takeIf { it.size == 2 }?.let { URLDecoder.decode(it[0], "UTF-8") to URLDecoder.decode(it[1], "UTF-8") } }.toMap()

        var msg = ""
        if (method == "POST" && path == "/add") {
            val urls = (form["url"] ?: "").lines().map { it.trim() }.filter { it.isNotEmpty() }
            msg = urls.joinToString("<br>") { u ->
                try { "Added " + esc(runBlocking { Addons.add(u) }) } catch (e: Exception) { "Couldn't add that one: " + esc(e.message ?: "unknown error") }
            }.ifEmpty { "Paste a manifest URL first." }
        } else if (method == "POST" && path == "/remove") {
            val i = form["i"]?.toIntOrNull()
            if (i != null) { val name = Addons.list.getOrNull(i)?.name; android.os.Handler(android.os.Looper.getMainLooper()).post { Addons.remove(i) }; Thread.sleep(150); msg = "Removed " + esc(name ?: "") }
        }
        else if (method == "POST" && path == "/follow") {
            val u = (form["url"] ?: "").trim()
            msg = if (u.isEmpty()) "Paste your list's address first." else runBlocking { RemoteAddons.follow(u) }.let { if (it.ok) "Following your list: " + esc(it.text) else esc(it.text) }
        } else if (method == "POST" && path == "/unfollow") {
            runBlocking(kotlinx.coroutines.Dispatchers.Main) { RemoteAddons.stop() }
            msg = "Stopped following the list."
        }
        val html = page(msg)
        val bytes = html.toByteArray(Charsets.UTF_8)
        val out = c.getOutputStream()
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
        out.write(bytes)
        out.flush()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun page(msg: String): String {
        val rows = Addons.list.mapIndexed { i, a ->
            if (a.remote) "<li><span>${esc(a.name)}</span><span class=from>From your list</span></li>"
            else "<li><span>${esc(a.name)}</span><form method=post action=/remove><input type=hidden name=i value=$i><button>Remove</button></form></li>"
        }.joinToString("")
        val remote = if (RemoteAddons.following.value) """<h2>Remote list</h2><p>This box follows your list. ${esc(RemoteAddons.status.value)}</p>
<form method=post action=/unfollow><button style="background:#222;color:#eee">Stop following and remove its addons</button></form>"""
            else """<h2>Remote list</h2><p>Or keep your addon links in an online text file, one per line (a secret GitHub Gist works well), and paste its address here once. Mirror follows the file each time it opens.</p>
<form method=post action=/follow><input type=url name=url autocomplete=off placeholder="https://gist.github.com/..."><button>Follow this list</button></form>"""
        return """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>Mirror addons</title><style>
body{font-family:system-ui,sans-serif;background:#000;color:#eee;margin:0;padding:28px;max-width:640px}
h1{font-weight:500;font-size:28px;margin:0 0 6px}p{color:#999;line-height:1.5}
h2{font-weight:500;font-size:20px;margin:34px 0 0}.from{color:#777;font-size:14px}input[type=url]{width:100%;box-sizing:border-box;background:#111;color:#eee;border:1px solid #333;border-radius:6px;padding:12px;font-size:15px}
textarea{width:100%;box-sizing:border-box;height:110px;background:#111;color:#eee;border:1px solid #333;border-radius:6px;padding:12px;font-size:15px}
button{background:#eee;color:#000;border:0;border-radius:6px;padding:10px 18px;font-size:15px;margin-top:10px}
ul{list-style:none;padding:0}li{display:flex;justify-content:space-between;align-items:center;border-bottom:1px solid #222;padding:10px 0}
li button{background:#222;color:#eee;margin:0}.msg{background:#16261a;color:#b6e3c0;padding:12px;border-radius:6px}
</style></head><body>
<h1>Mirror addons</h1><p>Paste one or more Stremio addon manifest URLs (one per line). They are saved on your TV box only.</p>
${if (msg.isNotEmpty()) "<p class=msg>$msg</p>" else ""}
<form method=post action=/add><textarea name=url placeholder="https://.../manifest.json"></textarea><button>Add to Mirror</button></form>
$remote
<h2>Installed</h2><ul>${rows.ifEmpty { "<li><span style=color:#777>None yet</span></li>" }}</ul>
</body></html>"""
    }
}
