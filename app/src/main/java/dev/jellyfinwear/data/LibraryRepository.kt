package dev.jellyfinwear.data

import android.util.Log
import dev.jellyfinwear.data.db.AlbumEntity
import dev.jellyfinwear.data.db.ArtistEntity
import dev.jellyfinwear.data.db.LibraryDao
import dev.jellyfinwear.data.db.TrackEntity
import dev.jellyfinwear.data.jellyfin.JellyfinBrowse
import dev.jellyfinwear.data.jellyfin.UrlConfig
import dev.jellyfinwear.data.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * Single source of truth for browsing: the UI always reads Room, and the network is only
 * ever a way to refill it. That is what lets the same screens work offline, and makes
 * "Downloads" a filter over the same tables rather than a parallel hierarchy.
 */
class LibraryRepository(
  private val dao: LibraryDao,
  private val browse: JellyfinBrowse,
  private val settings: SettingsRepository,
) {

  // ---- Reads (always local) ----------------------------------------------------------

  fun albumArtists(): Flow<List<ArtistEntity>> = dao.artists(albumArtists = true)
  fun albums(artistId: String): Flow<List<AlbumEntity>> = dao.albumsByArtist(artistId)
  fun allAlbums(): Flow<List<AlbumEntity>> = dao.allAlbums()
  fun tracks(albumId: String): Flow<List<TrackEntity>> = dao.tracksByAlbum(albumId)

  fun downloadedArtists(): Flow<List<ArtistEntity>> = dao.downloadedArtists()
  fun downloadedAlbums(artistId: String): Flow<List<AlbumEntity>> = dao.downloadedAlbumsByArtist(artistId)
  fun allDownloadedAlbums(): Flow<List<AlbumEntity>> = dao.downloadedAlbums()
  fun downloadedTracks(albumId: String): Flow<List<TrackEntity>> = dao.downloadedTracksByAlbum(albumId)
  fun allDownloadedTracks(): Flow<List<TrackEntity>> = dao.allDownloadedTracks()

  fun downloadedBytes(): Flow<Long> = dao.downloadedBytes()
  fun downloadedCount(): Flow<Int> = dao.downloadedCount()

  suspend fun track(id: String): TrackEntity? = dao.track(id)
  suspend fun tracksByIds(ids: List<String>): List<TrackEntity> = dao.tracks(ids)

  /**
   * Saved playback position for a track, or null if there is none or the server is
   * unreachable. Never throws: failing to resume must not stop playback from starting.
   *
   * Failures are logged rather than silently swallowed — a resume that quietly never
   * happens looks identical to a resume that is working and finding nothing, which is
   * exactly how the 404 on the old endpoint went unnoticed.
   */
  suspend fun resumePositionMs(trackId: String): Long? {
    val userId = settings.session.first()?.userId ?: return null
    return runCatching { browse.resumePositionMs(trackId, userId) }
      .onFailure { Log.w("LibraryRepository", "Could not read resume position for $trackId", it) }
      .getOrNull()
  }

  // ---- Refresh (network -> local) ----------------------------------------------------
  //
  // Each returns a Result so callers can surface "offline, showing cached" without the
  // cached content disappearing.

  suspend fun refreshAlbumArtists(): Result<Unit> = runCatching {
    dao.upsertArtists(browse.albumArtists())
  }

  suspend fun refreshAlbums(artistId: String): Result<Unit> = runCatching {
    persist(browse.albumsOfArtist(artistId))
  }

  suspend fun refreshAllAlbums(): Result<Unit> = runCatching {
    persist(browse.allAlbums())
  }

  /**
   * Writes an album page and its artist memberships.
   *
   * Order matters: the synthesised artist rows go in first (IGNORE, so they never
   * overwrite richer rows fetched from /Artists/AlbumArtists) so that the refs always
   * point at an artist that exists.
   */
  private suspend fun persist(page: dev.jellyfinwear.data.jellyfin.AlbumPage) {
    dao.insertArtistsIfAbsent(page.artists)
    dao.upsertAlbums(page.albums)
    dao.upsertAlbumArtistRefs(page.refs)
  }

  suspend fun refreshTracks(albumId: String): Result<Unit> = runCatching {
    dao.upsertTracks(browse.tracksOfAlbum(albumId))
  }

  suspend fun search(term: String): Result<SearchResults> = runCatching {
    val tracks = browse.searchTracks(term)
    val page = browse.searchAlbums(term)
    // Cache what we found so results stay tappable offline, downloads can reference them,
    // and anything downloaded from here still appears under an artist in Downloads.
    persist(page)
    dao.upsertTracks(tracks)
    SearchResults(albums = page.albums, tracks = tracks)
  }

  // ---- Shared URL configuration ------------------------------------------------------

  /** Null until a session exists; callers past the setup gate can assume non-null. */
  suspend fun urlConfig(): UrlConfig? {
    val session = settings.session.first() ?: return null
    return UrlConfig(
      baseUrl = session.baseUrl,
      token = session.accessToken,
      userId = session.userId,
      deviceId = settings.deviceId(),
    )
  }
}

data class SearchResults(
  val albums: List<AlbumEntity>,
  val tracks: List<TrackEntity>,
)
