package dev.jellyfinwear.data.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.media.MediaMetadataRetriever
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import dev.jellyfinwear.JellyfinWearApp
import dev.jellyfinwear.R
import dev.jellyfinwear.data.db.DownloadState
import dev.jellyfinwear.data.db.LibraryDao
import dev.jellyfinwear.data.db.TrackEntity
import dev.jellyfinwear.data.jellyfin.JellyfinUrls
import dev.jellyfinwear.data.jellyfin.UrlConfig
import dev.jellyfinwear.data.settings.AudioFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

private const val CHANNEL_ID = "downloads"
private const val NOTIFICATION_ID = 2001

/**
 * Drains the download queue one track at a time.
 *
 * Serial by design: transcoding is the bottleneck and the server is a Raspberry Pi, so
 * running several at once just makes every track slower and heats the watch for nothing.
 */
class DownloadWorker(
  context: Context,
  params: WorkerParameters,
) : CoroutineWorker(context, params) {

  private val container get() = (applicationContext as JellyfinWearApp).container
  private val dao: LibraryDao get() = container.libraryDao

  override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
    setForegroundSafely(0, 0)

    // A previous run may have been killed mid-track; those rows are stuck in RUNNING.
    dao.requeueInterrupted()
    // ...and may have left partial files behind. Nothing is in flight yet (this worker is
    // unique and serial), so every .part on disk is an orphan. Without this sweep they
    // are unreachable: delete()/deleteAll() only touch rows with a downloadPath, which a
    // failed download never gets, while StorageStats still counts the bytes as music.
    sweepPartials()

    val config = container.library.urlConfig() ?: return@withContext Result.retry()
    val format = container.settings.downloadFormat.first()
    val bitrate = container.settings.downloadBitrate.first()

    var completed = 0
    while (true) {
      if (isStopped) return@withContext Result.success()
      val track = dao.nextQueued() ?: break
      val remaining = dao.pendingCount()
      setForegroundSafely(completed, completed + remaining)

      dao.setDownloadState(track.id, DownloadState.RUNNING)
      runCatching { downloadOne(track, config, format, bitrate) }
        .onSuccess { result ->
          // Record what is actually on disk, not what was asked for: a track kept at
          // source quality is ORIGINAL even when the setting says Opus.
          val storedFormat = if (result.original) AudioFormat.ORIGINAL else format
          dao.markDownloaded(
            track.id,
            result.file.absolutePath,
            result.file.length(),
            storedFormat.name,
            bitrate.takeIf { storedFormat.isTranscoded },
          )
          completed++
        }
        .onFailure { error ->
          // A cancelled download is not a failed one: leave it QUEUED so it resumes
          // rather than needing the user to re-request it.
          if (isStopped) {
            dao.setDownloadState(track.id, DownloadState.QUEUED)
          } else {
            dao.setDownloadState(track.id, DownloadState.FAILED, error.message ?: "Download failed")
          }
        }
      // Clear live progress either way; durable state now lives in the database.
      container.downloads.reportProgress(track.id, null)
    }

    // Tracks queued in the window between the last nextQueued() and WorkManager marking
    // this run finished would otherwise sit QUEUED with no worker scheduled, because
    // start() uses KEEP and sees the run as still active. Retrying hands them to the next
    // run instead. Deliberately not a `continue` in the loop above: nextQueued() only sees
    // QUEUED rows while pendingCount() also counts RUNNING, so looping on that comparison
    // would busy-spin if a row were ever stuck.
    if (dao.pendingCount() > 0) Result.retry() else Result.success()
  }

  /**
   * Downloads one track to a `.part` file, validates it, then renames.
   *
   * Transcoded responses carry no `Content-Length` and answer `Range` requests with a
   * full `200` from byte 0, so resuming is impossible — a partial file must be discarded
   * and refetched, never appended to. Validating before the rename is what stops a
   * truncated file from being indistinguishable from a good one.
   */
  /** A finished file, and whether it is the server's original rather than a transcode. */
  private data class Downloaded(val file: File, val original: Boolean)

  private suspend fun downloadOne(
    track: TrackEntity,
    config: UrlConfig,
    format: AudioFormat,
    bitrate: Int,
  ): Downloaded {
    val directory = File(applicationContext.filesDir, "downloads").apply { mkdirs() }

    // Keeping the original applies whenever re-encoding would gain nothing, not only at
    // the Original quality setting — see JellyfinUrls.downloadsOriginal. It also yields an
    // exact expected size instead of an estimate, because the static endpoint sends
    // Content-Length.
    val original = JellyfinUrls.downloadsOriginal(
      format, bitrate, track.sourceContainer, track.sourceBitrate,
    )
    val extension = if (original) (track.sourceContainer ?: "audio") else format.ext
    val target = File(directory, "${track.id}.$extension")
    val part = File(directory, "${track.id}.part")
    part.delete()

    val url = JellyfinUrls.downloadUrl(
      config, track.id, format, bitrate, track.sourceContainer, track.sourceBitrate,
    )
    val expected = if (original) {
      track.sourceSizeBytes
    } else {
      JellyfinUrls.estimatedBytes(track.durationTicks, bitrate)
    }

    try {
      fetchTo(part, url, track, expected)
      validate(part, track, expected)
      if (!part.renameTo(target)) error("Could not finalise download")
    } catch (t: Throwable) {
      // Never leave a partial behind: it is unreachable from the UI but still occupies
      // space, and a truncated file must never be mistaken for a good one.
      part.delete()
      throw t
    }
    return Downloaded(target, original)
  }

  private suspend fun fetchTo(part: File, url: String, track: TrackEntity, expected: Long?) {
    val request = Request.Builder().url(url).build()
    container.okHttpClient.newCall(request).execute().use { response ->
      if (!response.isSuccessful) error("HTTP ${response.code}")
      val body = response.body ?: error("Empty response")
      part.outputStream().use { output ->
        body.byteStream().use { input ->
          val buffer = ByteArray(64 * 1024)
          var written = 0L
          while (true) {
            if (isStopped) error("Cancelled")
            val read = input.read(buffer)
            if (read == -1) break
            output.write(buffer, 0, read)
            written += read
            container.downloads.reportProgress(track.id, expected?.let { (written * 100 / it).toInt().coerceAtMost(99) })
          }
        }
      }
    }
  }

  private fun sweepPartials() {
    val directory = File(applicationContext.filesDir, "downloads")
    directory.listFiles { file -> file.extension == "part" }?.forEach { it.delete() }
  }

  /**
   * Guards against silent truncation, which is the documented failure mode of trusting a
   * chunked, length-less response (Finamp's issue #874 is still open for exactly this).
   *
   * Two independent checks: the size must be in the right ballpark, and the file must
   * actually decode with a duration close to what the server said.
   */
  private fun validate(file: File, track: TrackEntity, expected: Long?) {
    val size = file.length()
    if (size <= 0) error("Downloaded 0 bytes")

    if (expected != null && expected > 0) {
      val ratio = size.toDouble() / expected
      // Generous bounds: VBR and container overhead move the real figure around, but a
      // truncated file is off by far more than this.
      if (ratio < 0.5 || ratio > 2.5) {
        error("Size looks wrong (${size / 1024}kB vs ~${expected / 1024}kB expected)")
      }
    }

    val expectedMs = track.durationMs
    if (expectedMs > 0) {
      val actualMs = runCatching {
        MediaMetadataRetriever().use { retriever ->
          retriever.setDataSource(file.absolutePath)
          retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        }
      }.getOrNull()
      if (actualMs == null) error("File is not playable")
      // 10% tolerance covers encoder padding; a cut-off file is dramatically short.
      if (actualMs < expectedMs * 0.9) {
        error("File is truncated (${actualMs / 1000}s of ${expectedMs / 1000}s)")
      }
    }
  }

  private suspend fun setForegroundSafely(done: Int, total: Int) {
    runCatching { setForeground(foregroundInfo(done, total)) }
  }

  private fun foregroundInfo(done: Int, total: Int): ForegroundInfo {
    val manager = applicationContext.getSystemService(NotificationManager::class.java)
    if (manager.getNotificationChannel(CHANNEL_ID) == null) {
      manager.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW),
      )
    }
    val text = if (total > 0) "$done of $total" else "Preparing"
    val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_download)
      .setContentTitle("Downloading music")
      .setContentText(text)
      .setOngoing(true)
      .setSilent(true)
      .apply { if (total > 0) setProgress(total, done, false) }
      .build()
    return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
  }

  companion object {
    const val UNIQUE_WORK = "music-downloads"
  }
}
