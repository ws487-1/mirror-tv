package im.wills.mirror.ui

import android.content.Context
import android.graphics.Canvas as Paper
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.os.Handler
import android.os.HandlerThread
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.math.exp

/**
 * The greeting's loading line (Will, v45): thin, square-ended, as wide as the words above it. It follows the real work
 * ([towards] at the start of each step), creeping on while a step takes its time and never going back.
 *
 * Building Mirror's pages holds up the app's own drawing for a few frames at a time, which would make anything it draws
 * stutter. So the line has its own small surface and its own thread, in step with the screen, and stays smooth throughout.
 */
class LoadLine {
    // set by the app, read by the line's thread
    private class Step(val from: Float, val to: Float, val at: Long)
    @Volatile private var step = Step(0f, 0f, now())
    @Volatile private var shownAt = 0L
    @Volatile private var hiddenAt = 0L
    /** The line has reached its end. */
    @Volatile var full = false
        private set

    // the thread's own
    private var x = 0f
    private var v = 0f
    private var last = 0L

    private fun now() = android.os.SystemClock.uptimeMillis()

    /** Everything up to the last mark is done; the step that starts now ends at [to]. */
    fun towards(to: Float) { val s = step; if (to > s.to) step = Step(s.to, to, now()) }
    fun finish() { step = Step(1f, 1f, now()) }
    /** In and out with the words: the same fades and small moves. */
    fun show() { if (shownAt == 0L) shownAt = now() }
    fun hide() { if (hiddenAt == 0L) hiddenAt = now() }

    /** Moves the line on to time [t]: a spring without a bounce, so its speed never jumps. */
    internal fun move(t: Long) {
        val dt = if (last == 0L) 0f else ((t - last) / 1000f).coerceIn(0f, .05f)
        last = t
        val s = step
        // within a step: quick at first, slower the longer it takes, never past four fifths until it's done
        val goal = s.from + (s.to - s.from) * .8f * (1f - exp(-(t - s.at).coerceAtLeast(0L) / 900f))
        val k = 11f
        v += ((goal - x) * k * k - 2 * k * v) * dt
        x = maxOf(x, x + v * dt).coerceAtMost(1f)
        if (s.from >= 1f && x > .998f) { x = 1f; full = true }
    }

    private val paint = Paint()
    /** Draws it into [w] x [h] (the line sits in the middle, with room to move). [k]: pixels per canvas px. */
    internal fun draw(c: Paper, w: Float, h: Float, k: Float, t: Long) {
        c.drawColor(0, PorterDuff.Mode.CLEAR)
        if (shownAt == 0L) return
        val i = Ease.transform(((t - shownAt) / 1000f).coerceIn(0f, 1f))
        val o = if (hiddenAt == 0L) 0f else CssEase.transform(((t - hiddenAt) / 380f).coerceIn(0f, 1f))
        val a = i * (1f - o)
        val thick = maxOf(1f, Math.round(2 * k).toFloat())
        val top = h / 2 - thick / 2 + (1f - i) * 10 * k - o * 8 * k
        paint.color = android.graphics.Color.WHITE
        paint.alpha = (255 * .2f * a).toInt()
        c.drawRect(0f, top, w, top + thick, paint)
        paint.isAntiAlias = true // its end glides between pixels
        paint.alpha = (255 * a).toInt()
        c.drawRect(0f, top, w * x, top + thick, paint)
    }

    fun view(ctx: Context): SurfaceView = SurfaceView(ctx).apply {
        tag = this@LoadLine // for tests, which have no surface to draw on
        setZOrderOnTop(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        val k = Canvas.pxPerUnit
        holder.addCallback(object : SurfaceHolder.Callback {
            private var thread: HandlerThread? = null
            @Volatile private var on = false
            override fun surfaceCreated(h: SurfaceHolder) {
                val th = HandlerThread("load-line", android.os.Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
                thread = th; on = true
                Handler(th.looper).post {
                    val frames = Choreographer.getInstance()
                    frames.postFrameCallback(object : Choreographer.FrameCallback {
                        override fun doFrame(nanos: Long) {
                            if (!on) return
                            val t = nanos / 1_000_000
                            move(t)
                            runCatching { h.lockCanvas()?.let { c -> try { draw(c, c.width.toFloat(), c.height.toFloat(), k, t) } finally { h.unlockCanvasAndPost(c) } } }
                            // gone with the words: nothing left to draw
                            if (hiddenAt == 0L || t - hiddenAt < 500) frames.postFrameCallback(this)
                        }
                    })
                }
            }
            override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, height: Int) {}
            override fun surfaceDestroyed(h: SurfaceHolder) {
                // the surface can't be touched once this returns
                on = false
                thread?.let { it.quit(); runCatching { it.join(500) } }
                thread = null
            }
        })
    }

    companion object { /** The surface's height, canvas px: the line and its small moves. */ const val H = 40f }
}
