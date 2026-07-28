package dev.jellyfinwear

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.jellyfinwear.data.LibraryRepository
import dev.jellyfinwear.data.db.LibraryDatabase
import dev.jellyfinwear.data.download.DownloadRepository
import dev.jellyfinwear.data.download.StorageStats
import dev.jellyfinwear.data.jellyfin.JellyfinBrowse
import dev.jellyfinwear.data.jellyfin.JellyfinClient
import dev.jellyfinwear.data.settings.SettingsRepository
import dev.jellyfinwear.playback.PlaybackConnection
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Manual dependency graph. Everything is lazy so that constructing the container in
 * [JellyfinWearApp.onCreate] stays cheap — cold start on a watch matters.
 *
 * There is no DI framework here: the graph is small enough that one would only add
 * startup cost and indirection.
 */
class AppContainer(context: Context) {

  private val appContext = context.applicationContext

  val settings: SettingsRepository by lazy { SettingsRepository(appContext) }

  /**
   * Shared across media playback, downloads and artwork so they pool connections instead
   * of each opening their own to the same host.
   *
   * The read timeout is generous because a transcoding Raspberry Pi can take a while to
   * produce the first byte, and no write timeout applies since everything here is a GET.
   */
  val okHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .retryOnConnectionFailure(true)
      .build()
  }

  val jellyfin: JellyfinClient by lazy { JellyfinClient(appContext, settings) }

  private val database: LibraryDatabase by lazy { LibraryDatabase.create(appContext) }

  val libraryDao by lazy { database.libraryDao() }

  private val browse: JellyfinBrowse by lazy { JellyfinBrowse(jellyfin) }

  val library: LibraryRepository by lazy { LibraryRepository(libraryDao, browse, settings) }

  val downloads: DownloadRepository by lazy {
    DownloadRepository(appContext, libraryDao, browse, settings)
  }

  val storage: StorageStats by lazy { StorageStats(appContext) }

  @OptIn(UnstableApi::class)
  val playback: PlaybackConnection by lazy { PlaybackConnection(appContext) }
}
