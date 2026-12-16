package im.wills.mirror

import android.os.Bundle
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
import im.wills.mirror.ui.Key
import im.wills.mirror.ui.TextEntry
import im.wills.mirror.ui.GreetPhase
import im.wills.mirror.ui.Greeting
import im.wills.mirror.ui.MirrorRoot
import im.wills.mirror.ui.Nav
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
        setContent {
            val scope = rememberCoroutineScope()
            val n = remember { Nav(scope) }
            nav = n
            MirrorRoot(n)
        }
        // Quietly look for a newer build a few seconds after launch.
        Handler(Looper.getMainLooper()).postDelayed({ Updater.check(this, manual = false) }, 4000)
    }

    /** The 1920x1080 canvas scaled to fit the screen (letterboxed if the shape differs). */
    private fun measureCanvas() {
        val b = windowManager.currentWindowMetrics.bounds
        val density = resources.displayMetrics.density
        val wDp = b.width() / density
        val hDp = b.height() / density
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
        val k = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> Key.Up
            KeyEvent.KEYCODE_DPAD_DOWN -> Key.Down
            KeyEvent.KEYCODE_DPAD_LEFT -> Key.Left
            KeyEvent.KEYCODE_DPAD_RIGHT -> Key.Right
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> Key.Ok
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_DEL -> Key.Back
            else -> return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN) return true
        if (event.repeatCount > 0 && (k == Key.Ok || k == Key.Back)) return true
        // Held arrows: at most one step every 90 ms, so a held direction scrolls evenly instead of flooding the UI
        val now = event.eventTime
        if (event.repeatCount > 0 && now - lastArrow < 90) return true
        lastArrow = now
        val n = nav ?: return true
        // The launch greeting swallows keys; any key skips it.
        if (Greeting.phase.value != GreetPhase.Done) { Greeting.skip(); return true }
        Sound.play()
        if (!n.key(k)) finish()
        return true
    }
}
