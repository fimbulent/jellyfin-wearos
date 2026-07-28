package dev.jellyfinwear.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryDao {

  // ---- Browse (whole library) --------------------------------------------------------

  @Query("SELECT * FROM artists WHERE isAlbumArtist = :albumArtists ORDER BY sortName COLLATE NOCASE")
  fun artists(albumArtists: Boolean): Flow<List<ArtistEntity>>

  @Query(
    """
    SELECT a.* FROM albums a
    JOIN album_artist_refs r ON r.albumId = a.id
    WHERE r.artistId = :artistId
    ORDER BY a.year, a.sortName COLLATE NOCASE
    """
  )
  fun albumsByArtist(artistId: String): Flow<List<AlbumEntity>>

  @Query("SELECT * FROM albums ORDER BY sortName COLLATE NOCASE")
  fun allAlbums(): Flow<List<AlbumEntity>>

  @Query("SELECT * FROM tracks WHERE albumId = :albumId ORDER BY discNumber, trackNumber")
  fun tracksByAlbum(albumId: String): Flow<List<TrackEntity>>

  @Query("SELECT * FROM tracks WHERE id = :id")
  suspend fun track(id: String): TrackEntity?

  @Query("SELECT * FROM tracks WHERE id IN (:ids)")
  suspend fun tracks(ids: List<String>): List<TrackEntity>

  @Query("SELECT * FROM tracks WHERE albumId = :albumId ORDER BY discNumber, trackNumber")
  suspend fun tracksByAlbumOnce(albumId: String): List<TrackEntity>

  @Query("SELECT * FROM tracks WHERE downloadState = 'COMPLETE'")
  suspend fun allDownloadedTracksOnce(): List<TrackEntity>

  // ---- Browse (downloads only) -------------------------------------------------------
  //
  // The download hierarchy reuses these tables, so "Downloads" is the same navigation
  // with a completed-only filter rather than a parallel UI.

  @Query(
    """
    SELECT DISTINCT ar.* FROM artists ar
    JOIN album_artist_refs r ON r.artistId = ar.id
    JOIN tracks t ON t.albumId = r.albumId
    WHERE t.downloadState = 'COMPLETE'
    ORDER BY ar.sortName COLLATE NOCASE
    """
  )
  fun downloadedArtists(): Flow<List<ArtistEntity>>

  @Query(
    """
    SELECT DISTINCT a.* FROM albums a
    JOIN album_artist_refs r ON r.albumId = a.id
    JOIN tracks t ON t.albumId = a.id
    WHERE r.artistId = :artistId AND t.downloadState = 'COMPLETE'
    ORDER BY a.year, a.sortName COLLATE NOCASE
    """
  )
  fun downloadedAlbumsByArtist(artistId: String): Flow<List<AlbumEntity>>

  @Query(
    """
    SELECT * FROM albums WHERE id IN (
      SELECT DISTINCT albumId FROM tracks WHERE downloadState = 'COMPLETE' AND albumId IS NOT NULL
    )
    ORDER BY sortName COLLATE NOCASE
    """
  )
  fun downloadedAlbums(): Flow<List<AlbumEntity>>

  @Query(
    "SELECT * FROM tracks WHERE albumId = :albumId AND downloadState = 'COMPLETE' ORDER BY discNumber, trackNumber"
  )
  fun downloadedTracksByAlbum(albumId: String): Flow<List<TrackEntity>>

  @Query("SELECT * FROM tracks WHERE downloadState = 'COMPLETE' ORDER BY albumName, discNumber, trackNumber")
  fun allDownloadedTracks(): Flow<List<TrackEntity>>

  @Query("SELECT COALESCE(SUM(downloadBytes), 0) FROM tracks WHERE downloadState = 'COMPLETE'")
  fun downloadedBytes(): Flow<Long>

  @Query("SELECT COUNT(*) FROM tracks WHERE downloadState = 'COMPLETE'")
  fun downloadedCount(): Flow<Int>

  // ---- Download queue ----------------------------------------------------------------

  @Query("SELECT * FROM tracks WHERE downloadState IN ('QUEUED', 'RUNNING') ORDER BY albumName, discNumber, trackNumber")
  fun pendingDownloads(): Flow<List<TrackEntity>>

  @Query("SELECT * FROM tracks WHERE downloadState = 'QUEUED' ORDER BY albumName, discNumber, trackNumber LIMIT 1")
  suspend fun nextQueued(): TrackEntity?

  @Query("SELECT COUNT(*) FROM tracks WHERE downloadState IN ('QUEUED', 'RUNNING')")
  suspend fun pendingCount(): Int

  @Query("UPDATE tracks SET downloadState = :state, downloadError = :error WHERE id = :id")
  suspend fun setDownloadState(id: String, state: DownloadState, error: String? = null)

  @Query(
    """
    UPDATE tracks
    SET downloadState = 'COMPLETE', downloadPath = :path, downloadBytes = :bytes,
        downloadFormat = :format, downloadBitrate = :bitrate, downloadError = NULL
    WHERE id = :id
    """
  )
  suspend fun markDownloaded(id: String, path: String, bytes: Long, format: String, bitrate: Int?)

  @Query(
    """
    UPDATE tracks
    SET downloadState = 'NONE', downloadPath = NULL, downloadBytes = 0,
        downloadFormat = NULL, downloadBitrate = NULL, downloadError = NULL
    WHERE id = :id
    """
  )
  suspend fun clearDownload(id: String)

  @Query("UPDATE tracks SET downloadState = 'QUEUED', downloadError = NULL WHERE id IN (:ids) AND downloadState != 'COMPLETE'")
  suspend fun enqueue(ids: List<String>)

  /** RUNNING is not durable across process death; reset it so the worker can pick up again. */
  @Query("UPDATE tracks SET downloadState = 'QUEUED' WHERE downloadState = 'RUNNING'")
  suspend fun requeueInterrupted()

  @Query("UPDATE tracks SET downloadState = 'NONE' WHERE downloadState IN ('QUEUED', 'RUNNING')")
  suspend fun clearQueued()

  // ---- Cache writes ------------------------------------------------------------------

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertArtists(items: List<ArtistEntity>)

  /**
   * Artist rows synthesised from an album's AlbumArtists list. IGNORE so they never
   * overwrite the fuller rows (with artwork) that /Artists/AlbumArtists provides.
   */
  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertArtistsIfAbsent(items: List<ArtistEntity>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAlbumArtistRefs(items: List<AlbumArtistRef>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAlbums(items: List<AlbumEntity>)

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertTracksIfAbsent(items: List<TrackEntity>)

  /**
   * Refreshes library metadata without touching download bookkeeping. Tracks are inserted
   * only if absent and then updated field-by-field, because a blanket REPLACE would reset
   * downloadState and orphan every file on disk.
   */
  @Query(
    """
    UPDATE tracks SET
      name = :name, albumId = :albumId, albumName = :albumName, artistName = :artistName,
      albumArtistId = :albumArtistId, discNumber = :discNumber, trackNumber = :trackNumber,
      durationTicks = :durationTicks, imageTag = :imageTag,
      sourceContainer = :sourceContainer, sourceSizeBytes = :sourceSizeBytes
    WHERE id = :id
    """
  )
  suspend fun updateTrackMetadata(
    id: String,
    name: String,
    albumId: String?,
    albumName: String,
    artistName: String,
    albumArtistId: String?,
    discNumber: Int?,
    trackNumber: Int?,
    durationTicks: Long?,
    imageTag: String?,
    sourceContainer: String?,
    sourceSizeBytes: Long?,
  )

  @Transaction
  suspend fun upsertTracks(items: List<TrackEntity>) {
    insertTracksIfAbsent(items)
    items.forEach {
      updateTrackMetadata(
        id = it.id,
        name = it.name,
        albumId = it.albumId,
        albumName = it.albumName,
        artistName = it.artistName,
        albumArtistId = it.albumArtistId,
        discNumber = it.discNumber,
        trackNumber = it.trackNumber,
        durationTicks = it.durationTicks,
        imageTag = it.imageTag,
        sourceContainer = it.sourceContainer,
        sourceSizeBytes = it.sourceSizeBytes,
      )
    }
  }

  @Query("DELETE FROM artists")
  suspend fun clearArtists()

  @Query("DELETE FROM albums")
  suspend fun clearAlbums()

  @Query("DELETE FROM album_artist_refs")
  suspend fun clearAlbumArtistRefs()

  @Query("DELETE FROM tracks WHERE downloadState = 'NONE'")
  suspend fun clearUndownloadedTracks()
}
