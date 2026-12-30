package im.wills.mirror

import android.os.Bundle
import androidx.compose.runtime.snapshots.Snapshot
import im.wills.mirror.ui.Screen
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import im.wills.mirror.ui.Canvas
import im.wills.mirror.ui.Images
import im.wills.mirror.ui.Key
import im.wills.mirror.ui.TextEntry
import im.wills.mirror.ui.GreetPhase
import im.wills.mirror.ui.Greeting
import im.wills.mirror.ui.MirrorRoot
import im.wills.mirror.ui.Nav
import im.wills.mirror.ui.Voice
import im.wills.mirror.update.Updater

class MainActivity : ComponentActivity() {
    private var nav: Nav? = null
    private var lastArrow = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        measureCanvas()
        if (savedInstanceState == null) Greeting.reset()
        val asked = savedInstanceState == null && voice(intent)
        if (asked || !im.wills.mirror.data.Settings.greeting.value) Greeting.phase.value = GreetPhase.Done
        // with Mirror's screensaver on, the box's own one doesn't start over Mirror (ours moves, so nothing burns in)
        setContent {
            val saverOn = im.wills.mirror.data.Settings.saverAfter.value > 0
            androidx.compose.runtime.LaunchedEffect(saverOn) {
                if (saverOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            val scope = rememberCoroutineScope()
            val n = remember { Nav(scope) }
            nav = n
            Images.onTrim = { low -> n.side.trim(low) }
            androidx.compose.runtime.LaunchedEffect(n) { Voice.listen(n) }
            MirrorRoot(n)
        }
        // Quietly look for a newer build a few seconds after launch.
        // the cache guard: now, then every hour while Mirror is open (see Updater.guardCache)
        val guard = object : Runnable {
            override fun run() { val app = applicationContext; Thread { Updater.guardCache(app) }.start(); Handler(Looper.getMainLooper()).postDelayed(this, 3600_000L) }
        }
        if (!Updater.guardStarted) { Updater.guardStarted = true; guard.run() }
        // and again every 6 hours while it stays open (automatic downloads, or just the pop-up)
        if (!updateLoop) {
            updateLoop = true
            val again = object : Runnable { override fun run() { Updater.check(applicationContext, manual = false); if (updateLoopRan) im.wills.mirror.data.RemoteAddons.refresh(); updateLoopRan = true; Handler(Looper.getMainLooper()).postDelayed(this, 6 * 3600_000L) } }
            Handler(Looper.getMainLooper()).postDelayed(again, 4000)
        }
    }

    /** A mirror:// link (see [Voice]). True: it was one. */
    private fun voice(i: android.content.Intent?): Boolean {
        val uri = i?.data
        if (!Voice.isLink(uri) || i!!.flags and android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        Voice.send(uri!!)
        return true
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (!voice(intent)) return
        im.wills.mirror.ui.Screensaver.shown()
        Greeting.phase.value = GreetPhase.Done
    }

    override fun dump(prefix: String, fd: java.io.FileDescriptor?, writer: java.io.PrintWriter, args: Array<out String>?) {
        writer.println(Voice.status(nav, lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)))
        if (args?.firstOrNull() == "screen") return writer.println("SCREEN " + im.wills.mirror.ui.onScreen(window.decorView))
        if (args?.firstOrNull() != "status") super.dump(prefix, fd, writer, args)
    }

    override fun onStart() {
        super.onStart()
        im.wills.mirror.ui.Screensaver.shown()
        im.wills.mirror.data.RemoteAddons.opened()
    }

    override fun onResume() {
        super.onResume()
        im.wills.mirror.ui.Screensaver.shown()
    }

    override fun onStop() {
        super.onStop()
        im.wills.mirror.ui.Screensaver.hidden()
    }

    /** The 1920x1080 canvas scaled to fit the screen (letterboxed if the shape differs). */
    private fun measureCanvas() {
        val density = resources.displayMetrics.density
        val (w, h) = if (android.os.Build.VERSION.SDK_INT >= 30) windowManager.currentWindowMetrics.bounds.let { it.width() to it.height() }
            else android.util.DisplayMetrics().also { @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(it) }.let { it.widthPixels to it.heightPixels }
        val wDp = w / density
        val hDp = h / density
        val s = minOf(wDp / Canvas.W, hDp / Canvas.H)
        Canvas.scale = s
        Canvas.pxPerUnit = s * density
        Canvas.fontScale = resources.configuration.fontScale
        Canvas.screenW = (Canvas.W * Canvas.pxPerUnit).toInt().coerceAtMost(1920)
        Canvas.screenH = (Canvas.H * Canvas.pxPerUnit).toInt().coerceAtMost(1080)
    }

    // Remote only: arrows, OK and Back. Held OK and Back repeats are ignored. Back never leaves the app except from Home.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // While the TV's own keyboard is up for Search, keys belong to it.
        if (TextEntry.active) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) { if (event.action == KeyEvent.ACTION_UP) TextEntry.stop(); return true }
            return super.dispatchKeyEvent(event)
        }
        // play and pause keys, in the player only
        val p = Voice.player
        if (p != null && event.keyCode in listOf(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) p.play(when (event.keyCode) { KeyEvent.KEYCODE_MEDIA_PLAY -> true; KeyEvent.KEYCODE_MEDIA_PAUSE -> false; else -> null })
            return true
        }
        val k = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> Key.Up
            KeyEvent.KEYCODE_DPAD_DOWN -> Key.Down
            KeyEvent.KEYCODE_DPAD_LEFT -> Key.Left
            KeyEvent.KEYCODE_DPAD_RIGHT -> Key.Right
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> Key.Ok
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_DEL -> Key.Back
            else -> return super.dispatchKeyEvent(event)
        }
        val n = nav ?: return true
        // the screensaver: any key wakes it and does nothing else
        im.wills.mirror.ui.Screensaver.poke()
        if (im.wills.mirror.ui.Screensaver.active.value) { if (event.action == KeyEvent.ACTION_UP) im.wills.mirror.ui.Screensaver.active.value = false; return true }
        // OK fires on release, or as LongOk once held for 350 ms (open the source list yourself). 100 ms was shorter
        // than an ordinary press on most remotes, so ordinary presses were read as holds.
        if (k == Key.Ok) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    longFired = false
                    handler.removeCallbacks(longOk)
                    handler.postDelayed(longOk, LONG_OK_MS)
                }
            } else if (event.action == KeyEvent.ACTION_UP) {
                handler.removeCallbacks(longOk)
                n.held = false
                if (!longFired) send(n, Key.Ok)
            }
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) { n.hold(k, false); return true }
        if (event.repeatCount > 0 && k == Key.Back) return true
        if (event.repeatCount > 0 && Greeting.phase.value == GreetPhase.Done && (Updater.offer.value == null || im.wills.mirror.ui.updatePromptHidden(n)) && n.hold(k, true)) return true
        // Held arrows: at most one step every 90 ms, so a held direction scrolls evenly instead of flooding the UI.
        // Explore's word lists scroll by themselves while an arrow is held (just above).
        val now = event.eventTime
        if (event.repeatCount > 0 && now - lastArrow < n.top.repeatMs()) return true
        if (k != Key.Back) lastArrow = now
        // Back twice within 450 ms: home
        if (k == Key.Back) {
            val quick = now - lastBack < 450
            lastBack = now
            if (quick && n.stack.size > 1) { Sound.play(); n.home(); return true }
        }
        n.held = event.repeatCount > 0
        send(n, k)
        return true
    }

    private val handler = Handler(Looper.getMainLooper())
    private var longFired = false
    private var lastBack = 0L
    private val longOk = Runnable { nav?.let { longFired = true; send(it, Key.LongOk) } }

    /** Hand a key to the screen; the sound only plays when the key actually changed something (not at the end of a
     * row, the top of a list...) and never in the player. */
    private fun send(n: Nav, k: Key) {
        // The launch greeting swallows keys; any key skips it.
        if (Greeting.phase.value != GreetPhase.Done) { Greeting.skip(); return }
        // the update pop-up takes the keys while it shows (never over the player)
        if (Updater.offer.value != null && !im.wills.mirror.ui.updatePromptHidden(n)) {
            when (k) {
                Key.Left, Key.Right -> { val c = if (k == Key.Left) 0 else 1; if (Updater.progress.value == null && Updater.choice.intValue != c) { Updater.choice.intValue = c; Sound.play() } }
                Key.Ok -> { Sound.play(); if (Updater.choice.intValue == 0) Updater.accept(this) else Updater.later() }
                Key.Back -> { Sound.play(); Updater.later() }
                else -> {}
            }
            return
        }
        var writes = 0
        val obs = Snapshot.registerGlobalWriteObserver { writes++ }
        val used = try { n.key(k) } finally { obs.dispose() }
        if (!used) { finish(); return }
        if ((writes > 0 || k == Key.Back) && n.top.screen !is Screen.Player) Sound.play()
    }

    companion object { const val LONG_OK_MS = 350L; @Volatile var updateLoop = false; private var updateLoopRan = false }
}
