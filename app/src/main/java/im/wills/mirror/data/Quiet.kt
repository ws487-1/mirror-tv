package im.wills.mirror.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Threads for loading and preloading, a step below the ones that draw the screen: with every core busy, the animation goes first. */
object Quiet {
    val io: CoroutineDispatcher = pool("mirror-io", 12)
    val cpu: CoroutineDispatcher = pool("mirror-cpu", 3)

    private fun pool(name: String, n: Int): CoroutineDispatcher = ThreadPoolExecutor(n, n, 20, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
        Thread({ runCatching { android.os.Process.setThreadPriority(5) }; r.run() }, name).apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }.asCoroutineDispatcher()
}
