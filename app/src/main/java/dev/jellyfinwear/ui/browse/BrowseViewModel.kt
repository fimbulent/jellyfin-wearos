package dev.jellyfinwear.ui.browse

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.jellyfinwear.data.LibraryRepository
import dev.jellyfinwear.data.SearchResults
import dev.jellyfinwear.data.db.AlbumEntity
import dev.jellyfinwear.data.db.ArtistEntity
import dev.jellyfinwear.data.db.TrackEntity
import dev.jellyfinwear.data.jellyfin.JellyfinUrls
import dev.jellyfinwear.data.jellyfin.UrlConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Backs every browse screen. Lists always come from Room via [LibraryRepository]; the
 * refresh calls just refill it, so a failed refresh leaves cached content on screen
 * instead of blanking it.
 */
class BrowseViewModel(private val library: LibraryRepository) : ViewModel() {

  var urlConfig by mutableStateOf<UrlConfig?>(null)
    private set

  /** Screens currently fetching. Keyed so two screens can load independently. */
  var loading by mutableStateOf<Set<String>>(emptySet())
    private set

  var error by mutableStateOf<String?>(null)
    private set

  var searchResults by mutableStateOf<SearchResults?>(null)
    private set

  init {
    viewModelScope.launch { urlConfig = library.urlConfig() }
  }

  // ---- Lists -------------------------------------------------------------------------

  fun artists(downloadsOnly: Boolean): Flow<List<ArtistEntity>> =
    if (downloadsOnly) library.downloadedArtists() else library.albumArtists()

  fun albums(artistId: String, downloadsOnly: Boolean): Flow<List<AlbumEntity>> =
    if (downloadsOnly) library.downloadedAlbums(artistId) else library.albums(artistId)

  fun allAlbums(downloadsOnly: Boolean): Flow<List<AlbumEntity>> =
    if (downloadsOnly) library.allDownloadedAlbums() else library.allAlbums()

  fun tracks(albumId: String, downloadsOnly: Boolean): Flow<List<TrackEntity>> =
    if (downloadsOnly) library.downloadedTracks(albumId) else library.tracks(albumId)

  // ---- Refresh -----------------------------------------------------------------------

  fun refreshArtists(downloadsOnly: Boolean) {
    if (downloadsOnly) return // Downloads are local by definition.
    launchRefresh("artists") { library.refreshAlbumArtists() }
  }

  fun refreshAlbums(artistId: String, downloadsOnly: Boolean) {
    if (downloadsOnly) return
    launchRefresh("albums:$artistId") { library.refreshAlbums(artistId) }
  }

  fun refreshAllAlbums(downloadsOnly: Boolean) {
    if (downloadsOnly) return
    launchRefresh("allAlbums") { library.refreshAllAlbums() }
  }

  fun refreshTracks(albumId: String, downloadsOnly: Boolean) {
    if (downloadsOnly) return
    launchRefresh("tracks:$albumId") { library.refreshTracks(albumId) }
  }

  fun search(term: String) {
    if (term.isBlank()) return
    searchResults = null
    launchRefresh("search") {
      library.search(term).onSuccess { searchResults = it }
    }
  }

  fun isLoading(key: String) = key in loading

  private fun launchRefresh(key: String, block: suspend () -> Result<*>) {
    if (key in loading) return
    loading = loading + key
    viewModelScope.launch {
      val result = block()
      error = result.exceptionOrNull()?.let { "Offline — showing saved library" }
      loading = loading - key
    }
  }

  // ---- Artwork -----------------------------------------------------------------------

  /**
   * Art is requested at roughly the pixel size it is drawn at. Asking a Raspberry Pi to
   * resize full-resolution covers for a 40dp row is wasteful on both ends.
   */
  fun artwork(itemId: String, tag: String?, width: Int = 96): String? =
    urlConfig?.let { JellyfinUrls.imageUrl(it, itemId, tag, width) }
}
