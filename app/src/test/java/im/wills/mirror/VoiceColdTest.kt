package im.wills.mirror

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import im.wills.mirror.data.Addon
import im.wills.mirror.data.Addons
import im.wills.mirror.ui.GreetPhase
import im.wills.mirror.ui.Greeting
import im.wills.mirror.ui.PlayerHooks
import im.wills.mirror.ui.Voice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress

/** A voice link while Mirror is closed: no greeting, straight to the title; and the link is only used once. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1920dp-h1080dp-mdpi")
class VoiceColdTest {
    @get:Rule(order = 0) val warm = object : org.junit.rules.ExternalResource() {
        override fun before() { listOf("java.nio.Buffer","java.nio.ByteBuffer","java.nio.CharBuffer","java.nio.ShortBuffer","java.nio.IntBuffer","java.nio.LongBuffer","java.nio.FloatBuffer","java.nio.DoubleBuffer","java.io.FileDescriptor","java.lang.ref.Reference","java.lang.String","java.lang.Integer","java.lang.Boolean","java.lang.Double","java.lang.Long").forEach { Class.forName(it) }; java.nio.ShortBuffer.allocate(1); java.nio.FloatBuffer.allocate(1); java.nio.IntBuffer.allocate(1); android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).eraseColor(0) }
    }
    @get:Rule(order = 1) val rule = createEmptyComposeRule()

    @Test fun cold() {
        rule.mainClock.autoAdvance = false
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("mirror://play?title=Severance&season=1&episode=2"))
        // how Android finds Mirror for the link, and that web pages can't use it
        val found = ctx.packageManager.queryIntentActivities(Intent(i).addCategory(Intent.CATEGORY_DEFAULT), 0)
        check(found.any { it.activityInfo.name == MainActivity::class.java.name }) { "$found" }
        check(ctx.packageManager.queryIntentActivities(Intent(i).addCategory(Intent.CATEGORY_BROWSABLE), 0).isEmpty())

        val server = com.sun.net.httpserver.HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            val body = """{"streams":[{"name":"Fake","title":"One","url":"https://example.invalid/a.mkv"}]}""".toByteArray()
            x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) }
        }
        server.start()
        Addons.list.clear(); Addons.list += Addon("http://127.0.0.1:${server.address.port}/manifest.json", "Fake", emptyList(), true, null)
        PlayerHooks.engine = { _, _ -> FakeEngine() }
        val s = ActivityScenario.launch<MainActivity>(i.setComponent(ComponentName(ctx, MainActivity::class.java)))
        val end = System.currentTimeMillis() + 40_000
        while (Voice.player == null) {
            check(System.currentTimeMillis() < end) { "never played: ${Voice.request?.state} ${Voice.request?.note}" }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16)); rule.mainClock.advanceTimeBy(16); Thread.sleep(8)
        }
        check(Voice.player!!.args.episode == 2 && Greeting.phase.value == GreetPhase.Done)
        val r = Voice.request
        s.recreate()
        check(Voice.request === r) { "the link was used again" }
        server.stop(0)
    }
}
