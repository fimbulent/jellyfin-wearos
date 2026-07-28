package dev.jellyfinwear.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import dev.jellyfinwear.data.LibraryRepository
import dev.jellyfinwear.data.db.DownloadState
import dev.jellyfinwear.data.db.TrackEntity
import dev.jellyfinwear.data.jellyfin.JellyfinUrls
import dev.jellyfinwear.data.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import java.io.File

/**
 * Turns track ids into playable [MediaItem]s.
 *
 * This runs in the service rather than the UI on purpose: a `MediaController` strips
 * `localConfiguration` (and therefore the URI) when it sends items across the binder, so
 * the session has to resolve ids into real URIs itself.
 */
class QueueBuilder(
  private val library: LibraryRepository,
  private val settings: SettingsRepository,
) {

  /**
   * Where playback of [trackId] should start, or 0 for the beginning.
   *
   * The length check uses the locally cached duration, so this costs one network call at
   * most and none at all for a track we know is too short to resume — see [ResumePolicy].
   */
  suspend fun resumePositionMs(trackId: String): Long {
    val track = library.track(trackId) ?: return 0L
    if (track.durationMs < ResumePolicy.MIN_RESUMABLE_MS) return 0L
    val saved = library.resumePositionMs(trackId)
    return ResumePolicy.startPositionMs(track.durationMs, saved) ?: 0L
  }

  suspend fun resolve(mediaIds: List<String>): List<MediaItem> {
    val tracks = library.tracksByIds(mediaIds).associateBy { it.id }
    val config = library.urlConfig()
    val format = settings.streamFormat.first()
    val bitrate = settings.streamBitrate.first()
    // Preserve the caller's ordering; the DB query returns rows in its own order.
    return mediaIds.mapNotNull { id ->
      tracks[id]?.let { toMediaItem(it, config, format, bitrate) }
    }
  }

  private fun toMediaItem(
    track: TrackEntity,
    config: dev.jellyfinwear.data.jellyfin.UrlConfig?,
    format: dev.jellyfinwear.data.settings.AudioFormat,
    bitrate: Int,
  ): MediaItem? {
    val uri = localUri(track) ?: config?.let {
      Uri.parse(JellyfinUrls.streamUrl(it, track.id, format, bitrate))
    } ?: return null

    val artwork = config?.let {
      JellyfinUrls.imageUrl(it, track.albumId ?: track.id, track.imageTag, maxWidth = 320)
    }

    return MediaItem.Builder()
      .setMediaId(track.id)
      .setUri(uri)
      .setMediaMetadata(
        MediaMetadata.Builder()
          .setTitle(track.name)
          .setArtist(track.artistName.ifBlank { track.albumName })
          .setAlbumTitle(track.albumName)
          .setTrackNumber(track.trackNumber)
          .setDiscNumber(track.discNumber)
          .setArtworkUri(artwork?.let(Uri::parse))
          .setIsBrowsable(false)
          .setIsPlayable(true)
          .build(),
      )
      .build()
  }

  /**
   * A completed download always wins over streaming, regardless of the current quality
   * setting — the user asked for it to be on the watch so it should play from there, and
   * offline it is the only option. A missing file falls back to the network rather than
   * failing outright.
   */
  private fun localUri(track: TrackEntity): Uri? {
    if (track.downloadState != DownloadState.COMPLETE) return null
    val path = track.downloadPath ?: return null
    val file = File(path)
    return if (file.exists() && file.length() > 0) Uri.fromFile(file) else null
  }
}
