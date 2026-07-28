package dev.jellyfinwear.ui

import android.net.Uri

/**
 * Route table. Browse routes carry a `scope` segment so the library and the offline
 * "Downloads" section can share one set of destinations instead of duplicating them.
 */
object Nav {
  const val SETUP_SERVER = "setup/server"
  const val SETUP_LOGIN = "setup/login"

  const val HOME = "home"
  const val SEARCH = "search"
  const val NOW_PLAYING = "nowplaying"
  const val SETTINGS = "settings"
  const val STORAGE = "settings/storage"
  const val DOWNLOAD_QUEUE = "downloads/queue"

  const val LIBRARY = "library"
  const val DOWNLOADS = "downloads"

  const val ARTISTS = "artists/{scope}"
  const val ALBUMS = "albums/{scope}"
  const val ARTIST = "artist/{scope}/{artistId}/{artistName}"
  const val ALBUM = "album/{scope}/{albumId}/{albumName}"

  fun artists(scope: String) = "artists/$scope"
  fun albums(scope: String) = "albums/$scope"
  fun artist(scope: String, id: String, name: String) = "artist/$scope/$id/${Uri.encode(name)}"
  fun album(scope: String, id: String, name: String) = "album/$scope/$id/${Uri.encode(name)}"

  fun scopeIsDownloads(scope: String?) = scope == DOWNLOADS
}
