package im.wills.mirror

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import im.wills.mirror.data.Library
import kotlin.math.pow

/** The one navigation sound (the Deep set), for every action. Repeats closer than 55ms are dropped. */
object Sound {
    private var pool: SoundPool? = null
    private var id = 0
    private var loaded = false
    private var last = 0L

    fun init(ctx: Context) {
        val p = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ).build()
        p.setOnLoadCompleteListener { _, _, status -> loaded = status == 0 }
        id = p.load(ctx, R.raw.nav, 1)
        pool = p
    }

    fun play(force: Boolean = false) {
        val mode = im.wills.mirror.data.Settings.sounds.value
        if (mode == "off" && !force) return
        val p = pool ?: return
        if (!loaded) return
        val now = SystemClock.uptimeMillis()
        if (now - last < 55 && !force) return
        last = now
        val v = if (mode == "quiet") .5f else 1f
        p.play(id, v, v, 1, 0, 1f)
    }
}
