package im.wills.mirror

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.ui.Images

class MirrorApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Images.app = this
        Library.init(this)
        Sound.init(this)
    }

    // Bounded caches: the box has 2 GB of RAM.
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Tmdb.http })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("img")).maxSizeBytes(400L * 1024 * 1024).build() }
            .build()
}
