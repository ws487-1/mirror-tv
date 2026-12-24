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
import kotlinx.coroutines.launch

class MirrorApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Images.app = this
        im.wills.mirror.data.Crashes.install(this)
        im.wills.mirror.data.Settings.init(this)
        Library.init(this)
        im.wills.mirror.data.RatingStore.init(this)
        im.wills.mirror.data.CheckStore.init(this)
        deleteSharedPreferences("omdb") // OMDb answers from before v39
        Sound.init(this)
        im.wills.mirror.data.Addons.init(this)
        im.wills.mirror.data.RemoteAddons.init(this)
        if (BuildConfig.SAMPLE_WATCH) kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { im.wills.mirror.data.SampleWatch.seedOnce() }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // RUNNING_LOW while open, or the app went to the background: free decoded images and cached JSON
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            Images.trim(low = level < android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            Tmdb.trim()
        }
    }

    // Bounded caches for boxes with 1.5-2 GB of RAM. Memory: mostly posters (backdrops and logos keep their own small LRUs).
    // Disk: 80 MB at most, so storage never grows past that.
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            // reading and decoding pictures gives way to drawing: a box has four small cores for all of it
            .fetcherCoroutineContext(im.wills.mirror.data.Quiet.io).decoderCoroutineContext(im.wills.mirror.data.Quiet.cpu)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Tmdb.http })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("img")).maxSizeBytes(80L * 1024 * 1024).build() }
            .build()
}
