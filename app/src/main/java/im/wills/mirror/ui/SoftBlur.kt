package im.wills.mirror.ui

import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Blur for every Android version, in one place.
 *
 * Page backgrounds use it everywhere (see Images.peekBlur). Logo shadows are live on Android 12 and up (Compose's
 * BlurEffect); Android 7 to 11 ignore that, so they get a copy blurred here too: the picture is shrunk until the blur is
 * only a few pixels wide, blurred with three box passes (close to a true Gaussian), and drawn back at full size, where
 * the GPU's smooth scaling finishes the job. Shrunk that far, a whole backdrop takes well under a millisecond.
 */
object SoftBlur {
    /** True when the box blurs live (Android 12+). Screens check this; everything else is the fallback. */
    val live: Boolean = Build.VERSION.SDK_INT >= 31

    /** Target blur in the shrunk copy, in pixels (standard deviation). */
    private const val SMALL_SIGMA = 4f

    private val cache = object : LruCache<String, ImageBitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    /**
     * [src] blurred by [sigma] pixels of src (standard deviation). Cached under [key] (url + sigma), so a screen can
     * ask for it every frame. Only black-tinted copies are made when [shadow] is set (logo drop shadows).
     */
    fun blurred(key: String, src: ImageBitmap, sigma: Float, pad: Int = 0, shadow: Boolean = false): ImageBitmap {
        val k = "$key|${sigma.roundToInt()}|$pad|$shadow"
        cache.get(k)?.let { return it }
        val out = make(src.asAndroidBitmap(), sigma, pad, shadow).asImageBitmap()
        cache.put(k, out)
        return out
    }

    /** For tests: the same blur straight from an Android bitmap. */
    fun blurredBitmap(src: Bitmap, sigma: Float, pad: Int = 0, shadow: Boolean = false): Bitmap = make(src, sigma, pad, shadow)

    private fun make(src0: Bitmap, sigma: Float, pad: Int, shadow: Boolean): Bitmap {
        val src = if (Build.VERSION.SDK_INT >= 26 && src0.config == Bitmap.Config.HARDWARE) src0.copy(Bitmap.Config.ARGB_8888, false) else src0
        val s = (SMALL_SIGMA / sigma.coerceAtLeast(.1f)).coerceIn(.02f, 1f)
        val pw = ((src.width + 2 * pad) * s).roundToInt().coerceAtLeast(4)
        val ph = ((src.height + 2 * pad) * s).roundToInt().coerceAtLeast(4)
        val small = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(small).apply {
            val padS = pad * s
            drawBitmap(src, null, android.graphics.RectF(padS, padS, pw - padS, ph - padS), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        val px = IntArray(pw * ph)
        small.getPixels(px, 0, pw, 0, 0, pw, ph)
        if (shadow) for (i in px.indices) px[i] = px[i] and 0xFF000000.toInt()
        // three box passes of this radius give about SMALL_SIGMA
        val r = ((sqrt(12f * SMALL_SIGMA * SMALL_SIGMA / 3f + 1f) - 1f) / 2f).let { ceil(it).toInt() }.coerceAtLeast(1)
        val tmp = IntArray(px.size)
        repeat(3) {
            box(px, tmp, pw, ph, r, horizontal = true)
            box(tmp, px, pw, ph, r, horizontal = false)
        }
        small.setPixels(px, 0, pw, 0, 0, pw, ph)
        return small
    }

    /** One box pass along rows (or columns), edges clamped. Works on all four channels. */
    private fun box(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val step = if (horizontal) 1 else w
        val div = 2 * r + 1
        for (line in 0 until lines) {
            val base = if (horizontal) line * w else line
            var a = 0; var rr = 0; var g = 0; var b = 0
            for (i in -r..r) {
                val c = src[base + i.coerceIn(0, len - 1) * step]
                a += c ushr 24; rr += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255
            }
            for (i in 0 until len) {
                dst[base + i * step] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val out = src[base + (i - r).coerceIn(0, len - 1) * step]
                val inn = src[base + (i + r + 1).coerceIn(0, len - 1) * step]
                a += (inn ushr 24) - (out ushr 24)
                rr += ((inn shr 16) and 255) - ((out shr 16) and 255)
                g += ((inn shr 8) and 255) - ((out shr 8) and 255)
                b += (inn and 255) - (out and 255)
            }
        }
    }
}
