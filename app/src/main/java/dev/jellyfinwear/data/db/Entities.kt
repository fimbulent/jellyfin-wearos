package dev.jellyfinwear.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.jellyfinwear.data.jellyfin.JellyfinUrls

/**
 * Local mirror of the parts of the Jellyfin library we browse. Populated lazily as the
 * user navigates rather than by a full up-front sync — the library is ~4000 tracks and a
 * watch has no business downloading all of that metadata to show one artist list.
 *
 * Rows belonging to downloaded tracks are never evicted, so the same tables serve both
 * online browsing and the offline "Downloads" hierarchy.
 */

@Entity(tableName = "artists")
data class ArtistEntity(
  @PrimaryKey val id: String,
  val name: String,
  val sortName: String,
  val imageTag: String?,
  /** True when this artist appears as an *album* artist, which is the default browse axis. */
  val isAlbumArtist: Boolean,
)

@Entity(
  tableName = "albums",
  indices = [Index("albumArtistId"), Index("sortName")],
)
data class AlbumEntity(
  @PrimaryKey val id: String,
  val name: String,
  val sortName: String,
  /** Primary album artist, for display only. Membership is decided by [AlbumArtistRef]. */
  val albumArtistId: String?,
  val albumArtistName: String,
  val year: Int?,
  val imageTag: String?,
)

/**
 * Which artists an album belongs to.
 *
 * An album can have several album artists (splits, compilations, collaborations), so a
 * single `albumArtistId` column cannot express membership: filing by `albumArtists[0]`
 * makes the album vanish from the other artists' lists, and filing by "the artist we
 * browsed from" gets overwritten the next time the album is fetched in a different
 * context. This table is the only thing the artist → album queries consult, which is
 * also what keeps the online and offline hierarchies agreeing with each other.
 */
@Entity(
  tableName = "album_artist_refs",
  primaryKeys = ["albumId", "artistId"],
  indices = [Index("artistId")],
)
data class AlbumArtistRef(
  val albumId: String,
  val artistId: String,
)

/** How far a track has got through the download pipeline. */
enum class DownloadState { NONE, QUEUED, RUNNING, COMPLETE, FAILED }

@Entity(
  tableName = "tracks",
  indices = [Index("albumId"), Index("albumArtistId"), Index("downloadState")],
)
data class TrackEntity(
  @PrimaryKey val id: String,
  val name: String,
  val albumId: String?,
  val albumName: String,
  val artistName: String,
  val albumArtistId: String?,
  /** Disc number; Jellyfin calls this ParentIndexNumber. */
  val discNumber: Int?,
  val trackNumber: Int?,
  val durationTicks: Long?,
  val imageTag: String?,
  /** Container/bitrate of the *source* file on the server, used to show what direct play costs. */
  val sourceContainer: String?,
  val sourceSizeBytes: Long?,

  val downloadState: DownloadState = DownloadState.NONE,
  /** Absolute path of the completed file; null unless [downloadState] is COMPLETE. */
  val downloadPath: String? = null,
  val downloadBytes: Long = 0,
  /** Format/bitrate the file on disk was produced with, so Settings changes don't mislabel it. */
  val downloadFormat: String? = null,
  val downloadBitrate: Int? = null,
  val downloadError: String? = null,
) {
  val durationMs: Long get() = (durationTicks ?: 0L) / 10_000L

  /**
   * Bitrate of the file on the server, derived rather than stored.
   *
   * Deriving it dodges a schema migration, and it only has to be good enough to decide
   * whether transcoding would gain anything: measured within 0.03% of the bitrate the
   * server reports, and it errs high because tags and container overhead count towards
   * the byte count.
   */
  val sourceBitrate: Int? get() = JellyfinUrls.sourceBitrate(sourceSizeBytes, durationTicks)
}
