package dev.jellyfinwear

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath

/**
 * Application entry point. Owns [AppContainer], the manual dependency graph — there is no
 * DI framework here.
 */
class JellyfinWearApp : Application(), SingletonImageLoader.Factory {

  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
  }

  /**
   * Artwork loader. Caches are kept deliberately small: this is a watch, and the space
   * budget belongs to downloaded music, not album art. Image URLs carry the server's
   * image tag, so cached entries invalidate correctly when artwork changes.
   */
  override fun newImageLoader(context: PlatformContext): ImageLoader =
    ImageLoader.Builder(context)
      .components { add(OkHttpNetworkFetcherFactory()) }
      .memoryCache {
        MemoryCache.Builder().maxSizePercent(context, 0.15).build()
      }
      .diskCache {
        DiskCache.Builder()
          .directory(cacheDir.resolve("artwork").toOkioPath())
          .maxSizeBytes(24L * 1024 * 1024)
          .build()
      }
      .crossfade(true)
      .build()
}
