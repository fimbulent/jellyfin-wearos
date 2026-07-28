package dev.jellyfinwear.data.jellyfin

import dev.jellyfinwear.data.db.AlbumArtistRef
import dev.jellyfinwear.data.db.AlbumEntity
import dev.jellyfinwear.data.db.ArtistEntity
import dev.jellyfinwear.data.db.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.extensions.artistsApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import java.util.UUID

/** Page size for list endpoints. Large enough to usually be one round trip on a watch. */
private const val PAGE = 300

/** Hard ceiling so a pathological library can't spin forever on a watch. */
private const val MAX_ITEMS = 5_000

/**
 * Read-only browse calls against Jellyfin, mapped straight into Room entities.
 *
 * Only the fields the UI actually shows are kept — `BaseItemDto` is enormous and there is
 * no reason to mirror it.
 */
class JellyfinBrowse(private val client: JellyfinClient) {

  private val api get() = client.api

  suspend fun albumArtists(): List<ArtistEntity> = withContext(Dispatchers.IO) {
    paged { start ->
      api.artistsApi.getAlbumArtists(
        startIndex = start,
        limit = PAGE,
        sortBy = listOf(ItemSortBy.SORT_NAME),
        sortOrder = listOf(SortOrder.ASCENDING),
      ).content
    }.map { it.toArtist(isAlbumArtist = true) }
  }

  suspend fun allArtists(): List<ArtistEntity> = withContext(Dispatchers.IO) {
    paged { start ->
      api.artistsApi.getArtists(
        startIndex = start,
        limit = PAGE,
        sortBy = listOf(ItemSortBy.SORT_NAME),
        sortOrder = listOf(SortOrder.ASCENDING),
      ).content
    }.map { it.toArtist(isAlbumArtist = false) }
  }

  /**
   * Albums for an artist, from music libraries *and* from audio libraries that Jellyfin
   * does not classify as music.
   *
   * A library whose collection type is `books` (a spoken-word/talks library, say) holds
   * `AudioBook` items inside plain `Folder`s — it contains no `MusicAlbum` at all. Its
   * artists still appear in `/Artists/AlbumArtists`, so such an artist would show up in
   * the list and then open onto an empty screen. The two queries run concurrently, so
   * covering the second case costs no extra latency; for a normal music artist the
   * audiobook query simply comes back empty.
   */
  suspend fun albumsOfArtist(artistId: String): AlbumPage = withContext(Dispatchers.IO) {
    coroutineScope {
      val music = async { musicAlbumsOfArtist(artistId) }
      val talks = async { folderAlbumsOfArtist(artistId) }
      music.await() + talks.await()
    }
  }

  private suspend fun musicAlbumsOfArtist(artistId: String): AlbumPage =
    paged { start ->
      api.itemsApi.getItems(
        albumArtistIds = listOf(UUID.fromString(artistId)),
        includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
        recursive = true,
        startIndex = start,
        limit = PAGE,
        sortBy = listOf(ItemSortBy.PRODUCTION_YEAR, ItemSortBy.SORT_NAME),
        sortOrder = listOf(SortOrder.ASCENDING),
      ).content
    }.toAlbumPage(queriedArtistId = artistId)

  /**
   * Albums reconstructed from the items themselves, for audio filed outside a music
   * library.
   *
   * The containing `Folder`s cannot be queried directly: folders carry no artist
   * metadata, so `albumArtistIds` combined with `includeItemTypes=Folder` returns nothing.
   * The children do carry it — `Album`, `AlbumArtists` and `ParentId` are all populated —
   * so the folder set is recovered by grouping the artist's items by parent.
   */
  private suspend fun folderAlbumsOfArtist(artistId: String): AlbumPage =
    paged { start ->
      api.itemsApi.getItems(
        albumArtistIds = listOf(UUID.fromString(artistId)),
        includeItemTypes = listOf(BaseItemKind.AUDIO_BOOK),
        recursive = true,
        startIndex = start,
        limit = PAGE,
        sortBy = listOf(ItemSortBy.PRODUCTION_YEAR, ItemSortBy.SORT_NAME),
        sortOrder = listOf(SortOrder.ASCENDING),
        fields = listOf(ItemFields.PARENT_ID),
      ).content
    }.toFolderAlbumPage(queriedArtistId = artistId)

  suspend fun allAlbums(): AlbumPage = withContext(Dispatchers.IO) {
    paged { start ->
      api.itemsApi.getItems(
        includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
        recursive = true,
        startIndex = start,
        limit = PAGE,
        sortBy = listOf(ItemSortBy.SORT_NAME),
        sortOrder = listOf(SortOrder.ASCENDING),
      ).content
    }.toAlbumPage(queriedArtistId = null)
  }

  suspend fun tracksOfAlbum(albumId: String): List<TrackEntity> = withContext(Dispatchers.IO) {
    paged { start ->
      api.itemsApi.getItems(
        parentId = UUID.fromString(albumId),
        // AUDIO_BOOK is how Jellyfin types audio in a non-music library; without it the
        // talks folders synthesised by [folderAlbumsOfArtist] open onto nothing.
        includeItemTypes = listOf(BaseItemKind.AUDIO, BaseItemKind.AUDIO_BOOK),
        recursive = false,
        startIndex = start,
        limit = PAGE,
        // Disc, then track — Jellyfin calls disc ParentIndexNumber.
        sortBy = listOf(ItemSortBy.PARENT_INDEX_NUMBER, ItemSortBy.INDEX_NUMBER),
        sortOrder = listOf(SortOrder.ASCENDING),
        // PARENT_ID is not returned by default, and audio outside a music library has no
        // AlbumId — without it those tracks come back with no album to file them under.
        fields = listOf(ItemFields.MEDIA_SOURCES, ItemFields.PARENT_ID),
      ).content
    }.map { it.toTrack() }
  }

  /** Free-text search. `searchTerm` only takes effect together with `recursive`. */
  suspend fun searchTracks(term: String, limit: Int = 60): List<TrackEntity> =
    withContext(Dispatchers.IO) {
      api.itemsApi.getItems(
        searchTerm = term,
        includeItemTypes = listOf(BaseItemKind.AUDIO, BaseItemKind.AUDIO_BOOK),
        recursive = true,
        limit = limit,
        fields = listOf(ItemFields.MEDIA_SOURCES, ItemFields.PARENT_ID),
      ).content.items.orEmpty().map { it.toTrack() }
    }

  suspend fun searchAlbums(term: String, limit: Int = 40): AlbumPage =
    withContext(Dispatchers.IO) {
      api.itemsApi.getItems(
        searchTerm = term,
        includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
        recursive = true,
        limit = limit,
      ).content.items.orEmpty().toAlbumPage(queriedArtistId = null)
    }

  /**
   * How far into a track the user previously got, in milliseconds.
   *
   * Read from the server rather than stored locally, so a talk started in another Jellyfin
   * client carries on where it left off here.
   *
   * Goes through `/Items` with an explicit `userId` rather than the SDK's
   * `userLibraryApi.getItem`. Without a userId that helper resolves to `/UserItems/{id}`,
   * which **404s on Jellyfin 10.10.7** — and because the caller treats failure as "no
   * saved position", the effect was that resume silently never happened. `UserData` comes
   * back on `/Items` by default, so no extra fields are needed.
   *
   * Returns null when offline or when the server has no position, which callers treat as
   * "start from the beginning".
   */
  suspend fun resumePositionMs(trackId: String, userId: String): Long? = withContext(Dispatchers.IO) {
    val ticks = api.itemsApi.getItems(
      ids = listOf(UUID.fromString(trackId)),
      userId = UUID.fromString(userId),
      limit = 1,
    ).content.items.orEmpty().firstOrNull()?.userData?.playbackPositionTicks
    ticks?.takeIf { it > 0 }?.div(10_000L)
  }

  /** Walks pages until the server stops returning items or [MAX_ITEMS] is reached. */
  private suspend fun paged(
    fetch: suspend (start: Int) -> org.jellyfin.sdk.model.api.BaseItemDtoQueryResult,
  ): List<BaseItemDto> {
    val all = mutableListOf<BaseItemDto>()
    var start = 0
    while (start < MAX_ITEMS) {
      val page = fetch(start).items.orEmpty()
      if (page.isEmpty()) break
      all += page
      if (page.size < PAGE) break
      start += page.size
    }
    return all
  }
}

private fun BaseItemDto.primaryTag(): String? = imageTags?.get(ImageType.PRIMARY)

private fun BaseItemDto.toArtist(isAlbumArtist: Boolean) = ArtistEntity(
  id = id.toString(),
  name = name.orEmpty(),
  sortName = sortName ?: name.orEmpty(),
  imageTag = primaryTag(),
  isAlbumArtist = isAlbumArtist,
)

/**
 * Albums plus everything needed to file them.
 *
 * [refs] is the real membership relation, and [artists] carries minimal rows synthesised
 * from each album's AlbumArtists. Without those, an artist reached only via Search or the
 * flat Albums list would have no row at all, and the whole Downloads section — which
 * joins artists → refs → tracks — would come back empty.
 */
data class AlbumPage(
  val albums: List<AlbumEntity>,
  val refs: List<AlbumArtistRef>,
  val artists: List<ArtistEntity>,
) {
  /** Combines pages from different queries; ids are server-unique, so dedupe by id. */
  operator fun plus(other: AlbumPage) = AlbumPage(
    albums = (albums + other.albums).distinctBy { it.id },
    refs = (refs + other.refs).distinct(),
    artists = (artists + other.artists).distinctBy { it.id },
  )
}

private fun List<BaseItemDto>.toAlbumPage(queriedArtistId: String?): AlbumPage {
  val albums = map { it.toAlbum() }
  val refs = mutableListOf<AlbumArtistRef>()
  val artists = mutableListOf<ArtistEntity>()
  for (dto in this) {
    val albumId = dto.id.toString()
    // Every listed album artist is a real membership, so a split or compilation shows up
    // under each of them rather than only the first.
    dto.albumArtists.orEmpty().forEach { pair ->
      val artistId = pair.id.toString()
      refs += AlbumArtistRef(albumId = albumId, artistId = artistId)
      artists += ArtistEntity(
        id = artistId,
        name = pair.name.orEmpty(),
        sortName = pair.name.orEmpty(),
        imageTag = null,
        isAlbumArtist = true,
      )
    }
    // Keep the browsed-from artist even if the server omits it from AlbumArtists.
    if (queriedArtistId != null && refs.none { it.albumId == albumId && it.artistId == queriedArtistId }) {
      refs += AlbumArtistRef(albumId = albumId, artistId = queriedArtistId)
    }
  }
  return AlbumPage(albums = albums, refs = refs.distinct(), artists = artists.distinctBy { it.id })
}

/**
 * Rebuilds the album layer from the items inside it, keyed on `ParentId`.
 *
 * Used for audio outside a music library, where the container is a bare `Folder` with no
 * artist metadata of its own. Everything the album row needs lives on the children: the
 * folder's display name arrives as each child's `Album` tag, and the year as
 * `ProductionYear`. Talks libraries carry no cover art, so `imageTag` is left null — the
 * UI already falls back to a placeholder for that.
 */
private fun List<BaseItemDto>.toFolderAlbumPage(queriedArtistId: String): AlbumPage {
  val albums = mutableListOf<AlbumEntity>()
  val refs = mutableListOf<AlbumArtistRef>()
  val artists = mutableListOf<ArtistEntity>()

  for ((parent, children) in groupBy { it.parentId?.toString() }) {
    // Without a parent there is no album to file the item under, and without a name there
    // would be nothing to show in the list.
    val albumId = parent ?: continue
    val title = children.firstNotNullOfOrNull { it.album?.takeIf(String::isNotBlank) } ?: continue
    val credited = children.flatMap { it.albumArtists.orEmpty() }.distinctBy { it.id }

    albums += AlbumEntity(
      id = albumId,
      name = title,
      sortName = title,
      albumArtistId = credited.firstOrNull()?.id?.toString() ?: queriedArtistId,
      albumArtistName = children.firstNotNullOfOrNull { it.albumArtist }
        ?: credited.firstOrNull()?.name.orEmpty(),
      year = children.firstNotNullOfOrNull { it.productionYear },
      imageTag = null,
    )
    credited.forEach { pair ->
      refs += AlbumArtistRef(albumId = albumId, artistId = pair.id.toString())
      artists += ArtistEntity(
        id = pair.id.toString(),
        name = pair.name.orEmpty(),
        sortName = pair.name.orEmpty(),
        imageTag = null,
        isAlbumArtist = true,
      )
    }
    if (credited.none { it.id.toString() == queriedArtistId }) {
      refs += AlbumArtistRef(albumId = albumId, artistId = queriedArtistId)
    }
  }
  return AlbumPage(albums = albums, refs = refs.distinct(), artists = artists.distinctBy { it.id })
}

private fun BaseItemDto.toAlbum() = AlbumEntity(
  id = id.toString(),
  name = name.orEmpty(),
  sortName = sortName ?: name.orEmpty(),
  // Display only; membership lives in AlbumArtistRef.
  albumArtistId = albumArtists?.firstOrNull()?.id?.toString(),
  albumArtistName = albumArtist ?: albumArtists?.firstOrNull()?.name.orEmpty(),
  year = productionYear,
  imageTag = primaryTag(),
)

private fun BaseItemDto.toTrack(): TrackEntity {
  val source = mediaSources?.firstOrNull()
  return TrackEntity(
    id = id.toString(),
    name = name.orEmpty(),
    // Audio outside a music library has no AlbumId — its parent folder plays that role,
    // and is the id [toFolderAlbumPage] files the album under.
    albumId = albumId?.toString() ?: parentId?.toString(),
    albumName = album.orEmpty(),
    artistName = artists?.joinToString(", ").orEmpty().ifBlank { albumArtist.orEmpty() },
    albumArtistId = albumArtists?.firstOrNull()?.id?.toString(),
    discNumber = parentIndexNumber,
    trackNumber = indexNumber,
    durationTicks = runTimeTicks,
    // Tracks usually carry no art of their own; fall back to the album's.
    imageTag = primaryTag() ?: albumPrimaryImageTag,
    sourceContainer = source?.container ?: container,
    sourceSizeBytes = source?.size,
  )
}
