package im.wills.mirror.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.exp

/**
 * Where a progress bar stands, worked out for every frame drawn (Will, v45: completely smooth, playing or seeking).
 * Between the player's own reports it moves at playing speed; a seek glides to its new place in about a third of a second.
 * Read it while drawing only, so nothing is composed again as it moves.
 */
class Playhead {
    /** 0..1 of the whole. */
    var at by mutableFloatStateOf(0f)
        private set
    /** How much is loaded, 0..1. */
    var loaded by mutableFloatStateOf(0f)
        private set
    private var ms = -1.0
    private var buf = 0.0

    /** Moves on by [dt] seconds towards [target] ms, the player's own position. [rate]: playing speed, 0 while it stands still. */
    internal fun move(dt: Float, target: Long, dur: Long, rate: Float, buffered: Long) {
        if (dur <= 0) return
        if (ms < 0) { ms = target.toDouble(); buf = buffered.toDouble() }
        ms += dt * 1000.0 * rate
        // far off: a seek, so go there. Close: a player that only reports now and then (VLC) mustn't make it jerk.
        val off = target - ms
        ms += off * (1 - exp(-dt / if (abs(off) > 400) .1 else .6))
        buf += (buffered - buf) * (1 - exp(-dt / .3))
        val a = (ms / dur).coerceIn(0.0, 1.0).toFloat(); val b = (buf / dur).coerceIn(0.0, 1.0).toFloat()
        // under a tenth of a pixel isn't worth a new frame over a 4K picture
        if (abs(a - at) > STEP || a != at && (a == 0f || a == 1f)) at = a
        if (abs(b - loaded) > STEP) loaded = b
    }

    /** Follows the player for as long as the bar is on screen. */
    suspend fun follow(target: () -> Long, dur: () -> Long, rate: () -> Float, buffered: () -> Long = { 0L }) {
        ms = -1.0 // it has moved on unseen: start from where it is now
        var last = 0L
        while (true) withFrameNanos { n ->
            val dt = if (last == 0L) 0f else ((n - last) / 1e9f).coerceIn(0f, .1f)
            last = n
            move(dt, target(), dur(), rate(), buffered())
        }
    }

    private companion object { const val STEP = .1f / 1728f }
}
