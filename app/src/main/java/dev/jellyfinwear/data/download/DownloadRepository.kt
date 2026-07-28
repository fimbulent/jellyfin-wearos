package dev.jellyfinwear.data.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dev.jellyfinwear.data.db.LibraryDao
import dev.jellyfinwear.data.db.TrackEntity
import dev.jellyfinwear.data.jellyfin.JellyfinBrowse
import dev.jellyfinwear.data.settings.DownloadPolicy
import dev.jellyfinwear.data.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.io.File

/**
 * Public face of downloading: enqueue, cancel, delete, observe.
 *
 * Live byte progress is kept in memory rather than in Room — it changes many times a
 * second per track and writing that to disk would be pointless churn. Durable state
 * (queued / complete / failed) lives in the database.
 */
class DownloadRepository(
  private val context: Context,
  private val dao: LibraryDao,
  private val browse: JellyfinBrowse,
  private val settings: SettingsRepository,
) {

  private val _progress = MutableStateFlow<Map<String, Int>>(emptyMap())

  /** Track id → percent complete, present only while a track is actively downloading. */
  val progress = _progress.asStateFlow()

  fun pending(): Flow<List<TrackEntity>> = dao.pendingDownloads()

  internal fun reportProgress(trackId: String, percent: Int?) {
    _progress.value = if (percent == null) {
      _progress.value - trackId
    } else {
      _progress.value + (trackId to percent)
    }
  }

  suspend fun downloadTracks(trackIds: List<String>) {
    if (trackIds.isEmpty()) return
    dao.enqueue(trackIds)
    start()
  }

  /** Queues a whole album, fetching its track list first if it isn't cached yet. */
  suspend fun downloadAlbum(albumId: String) {
    val cached = dao.tracksByAlbumOnce(albumId)
    val tracks = cached.ifEmpty {
      browse.tracksOfAlbum(albumId).also { dao.upsertTracks(it) }
    }
    downloadTracks(tracks.map { it.id })
  }

  /**
   * Queues everything by an artist. Walks the artist's albums so tracks filed under a
   * compilation still come along.
   */
  suspend fun downloadArtist(artistId: String) {
    val page = browse.albumsOfArtist(artistId)
    dao.insertArtistsIfAbsent(page.artists)
    dao.upsertAlbums(page.albums)
    dao.upsertAlbumArtistRefs(page.refs)
    val ids = mutableListOf<String>()
    for (album in page.albums) {
      val tracks = browse.tracksOfAlbum(album.id)
      dao.upsertTracks(tracks)
      ids += tracks.map { it.id }
    }
    downloadTracks(ids)
  }

  /** Removes the file and resets the row so the track shows as streamable again. */
  suspend fun delete(trackIds: List<String>) {
    for (id in trackIds) {
      dao.track(id)?.downloadPath?.let { File(it).delete() }
      dao.clearDownload(id)
    }
  }

  suspend fun deleteAlbum(albumId: String) =
    delete(dao.tracksByAlbumOnce(albumId).map { it.id })

  suspend fun deleteAll() = delete(dao.allDownloadedTracksOnce().map { it.id })

  /** User-initiated "cancel everything": stops the worker and empties the queue. */
  suspend fun cancelAll() {
    WorkManager.getInstance(context).cancelUniqueWork(DownloadWorker.UNIQUE_WORK)
    dao.clearQueued()
    _progress.value = emptyMap()
  }

  /**
   * Re-enqueues the worker under the current policy, keeping the queue intact.
   *
   * Used when the policy changes: the queued tracks must survive, so this deliberately
   * does not go through [cancelAll], which would discard them.
   */
  suspend fun reschedule() {
    WorkManager.getInstance(context).cancelUniqueWork(DownloadWorker.UNIQUE_WORK)
    // cancelUniqueWork leaves the in-flight track marked RUNNING; put it back in the queue.
    dao.requeueInterrupted()
    _progress.value = emptyMap()
    start()
  }

  /**
   * Kicks the worker. [ExistingWorkPolicy.KEEP] means enqueuing more tracks while a run
   * is in flight simply extends that run rather than starting a second one.
   */
  suspend fun start() {
    val policy = settings.downloadPolicy.first()
    val request = OneTimeWorkRequestBuilder<DownloadWorker>()
      .setConstraints(policy.toConstraints())
      .build()
    WorkManager.getInstance(context)
      .enqueueUniqueWork(DownloadWorker.UNIQUE_WORK, ExistingWorkPolicy.KEEP, request)
  }

  /**
   * A watch on Bluetooth tether reports a metered connection, so UNMETERED effectively
   * means "real Wi-Fi" — which is what makes multi-gigabyte downloads bearable.
   */
  private fun DownloadPolicy.toConstraints(): Constraints = when (this) {
    DownloadPolicy.CHARGING_AND_UNMETERED -> Constraints.Builder()
      .setRequiredNetworkType(NetworkType.UNMETERED)
      .setRequiresCharging(true)
      .build()

    DownloadPolicy.UNMETERED -> Constraints.Builder()
      .setRequiredNetworkType(NetworkType.UNMETERED)
      .setRequiresBatteryNotLow(true)
      .build()

    DownloadPolicy.ANY -> Constraints.Builder()
      .setRequiredNetworkType(NetworkType.CONNECTED)
      .build()
  }
}
