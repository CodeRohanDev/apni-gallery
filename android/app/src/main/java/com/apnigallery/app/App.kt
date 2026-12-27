package com.apnigallery.app

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.gif.AnimatedImageDecoder
import coil3.key.Keyer
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Survives screens closing, e.g. while saving a family video to the phone. */
val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** Android's own cached thumbnail; far faster than decoding the full photo. */
data class LocalThumb(val uri: Uri, val taken: Long)

class App : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Api.init(this)
        Uploads.init(this)
        androidx.work.WorkManager.getInstance(this).cancelUniqueWork("news") // 3.0 test builds polled every 15 minutes
        appScope.launch { Api.signedIn.collect { if (it) News.register() } }
        AutoSend.watch(this)
    }

    override fun newImageLoader(context: Context) = ImageLoader.Builder(context)
        .components {
            add(Keyer<LocalThumb> { d, _ -> "${d.uri}@${d.taken}" })
            add(Fetcher.Factory<LocalThumb> { d, _, _ ->
                Fetcher {
                    val bmp: Bitmap = contentResolver.loadThumbnail(d.uri, Size(720, 720), null)
                    ImageFetchResult(bmp.asImage(), isSampled = true, dataSource = DataSource.DISK)
                }
            })
            add(OkHttpNetworkFetcherFactory(callFactory = { Api.client.newBuilder().addInterceptor(Downloads.watch).build() }))
            add(AnimatedImageDecoder.Factory())
        }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(1_000_000_000).build() }
        .crossfade(true)
        .build()
}
